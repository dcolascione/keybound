package dev.keybound.app;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.spec.*;
import java.util.*;

public final class PkiHarness {
    static int checks;
    interface Checked { void run() throws Exception; }
    static void reject(String name, Checked code) throws Exception {
        try { code.run(); } catch(Exception expected) { checks++; return; }
        throw new AssertionError("Accepted invalid input: "+name);
    }
    public static void main(String[] args) throws Exception {
        Path dir=Path.of(args[1]);
        if(args[0].equals("csr")) {
            KeyPairGenerator generator=KeyPairGenerator.getInstance("EC");generator.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair pair=generator.generateKeyPair();
            Pki.checkTlsSigning(pair);checks++;
            KeyPairGenerator rsa=KeyPairGenerator.getInstance("RSA");
            rsa.initialize(new RSAKeyGenParameterSpec(2048,RSAKeyGenParameterSpec.F4));
            KeyPair rsaPair=rsa.generateKeyPair(),rsaOther=rsa.generateKeyPair();
            if(!Pki.isRsa2048(rsaPair.getPublic())||!"RSA-2048".equals(Pki.keyLabel(rsaPair.getPublic())))throw new AssertionError("RSA dispatch");checks++;
            Pki.checkRsaTlsSigning(rsaPair);checks++;
            Pki.checkRsaRawBridge(rsaPair);checks++;
            reject("raw RSA bridge public-key mismatch",()->Pki.checkRsaRawBridge(new KeyPair(rsaOther.getPublic(),rsaPair.getPrivate())));
            Pki.checkRsaPkcs1Prehashed(rsaPair,false);checks++;
            Pki.checkRsaPkcs1Prehashed(rsaPair,true);checks++;
            reject("RSA raw PKCS#1 public-key mismatch",()->Pki.checkRsaPkcs1Prehashed(new KeyPair(rsaOther.getPublic(),rsaPair.getPrivate()),false));
            if(Pki.isP256(rsaPair.getPublic()))throw new AssertionError("RSA labeled P-256");checks++;
            KeyPairGenerator p384=KeyPairGenerator.getInstance("EC");p384.initialize(new ECGenParameterSpec("secp384r1"));
            if(Pki.isP256(p384.generateKeyPair().getPublic()))throw new AssertionError("P-384 labeled P-256");checks++;
            Pki.validateCommonName("𐐀".repeat(64));checks++;
            reject("65 supplementary code points",()->Pki.validateCommonName("𐐀".repeat(65)));
            reject("RSA-PSS public-key mismatch",()->Pki.checkRsaTlsSigning(new KeyPair(rsaOther.getPublic(),rsaPair.getPrivate())));
            reject("RSA CSR public-key mismatch",()->Pki.csr(new KeyPair(rsaOther.getPublic(),rsaPair.getPrivate()),"rsa"));
            rsa.initialize(3072);
            KeyPair rsa3072=rsa.generateKeyPair();
            if(!"RSA-3072".equals(Pki.keyLabel(rsa3072.getPublic())))throw new AssertionError("RSA size label");checks++;
            Files.writeString(dir.resolve("rsa-3072.csr"),Pki.pem("CERTIFICATE REQUEST",Pki.csr(rsa3072,"rsa-3072")));
            KeyPair ed=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            if(!Pki.isEd25519(ed.getPublic())||!"Ed25519".equals(Pki.keyLabel(ed.getPublic())))throw new AssertionError("Ed25519 dispatch");checks++;
            Files.writeString(dir.resolve("ed25519.csr"),Pki.pem("CERTIFICATE REQUEST",Pki.csr(ed,"ed25519")));
            KeyPair ec384=p384.generateKeyPair();
            if(!Pki.isCurve(ec384.getPublic(),"secp384r1")||!"P-384".equals(Pki.keyLabel(ec384.getPublic())))throw new AssertionError("P-384 dispatch");checks++;
            Files.writeString(dir.resolve("p384.csr"),Pki.pem("CERTIFICATE REQUEST",Pki.csr(ec384,"p384")));
            byte[] rsaReq=Pki.csr(rsaPair,"rsa-test");
            Pki.DerReader seq=new Pki.DerReader(new Pki.DerReader(rsaReq).read(0x30));
            seq.read(0x30);
            if(!Arrays.equals(seq.read(0x30),Pki.hex("06092a864886f70d01010b0500")))throw new AssertionError("RSA signature OID or NULL");checks++;
            Files.writeString(dir.resolve("rsa.csr"),Pki.pem("CERTIFICATE REQUEST",rsaReq));
            Files.write(dir.resolve("rsa-public.der"),rsaPair.getPublic().getEncoded());
            CsrSubject dedicated=new CsrSubject(Map.of("cn","dedicated-rsa","dns","device.example"));
            Files.writeString(dir.resolve("dedicated-rsa.csr"),Pki.pem("CERTIFICATE REQUEST",Pki.csr(rsaPair,dedicated,true)));
            CsrSubject onlyEku=new CsrSubject(Map.of("cn","only-eku","ku","omit","eku","default","dns","device.example"));
            CsrSubject onlyKu=new CsrSubject(Map.of("cn","only-ku","ku","digitalSignature","eku","omit"));
            CsrSubject neither=new CsrSubject(Map.of("cn","neither","ku","omit","eku","omit"));
            CsrSubject explicit=new CsrSubject(Map.of("cn","explicit","ku","digitalSignature","eku","clientAuth"));
            for(CsrSubject fixture:List.of(onlyEku,onlyKu,neither,explicit)){
                Files.writeString(dir.resolve(fixture.cn()+".csr"),Pki.pem("CERTIFICATE REQUEST",
                    Pki.csr(rsaPair,fixture,fixture!=explicit)));
            }
            X509Certificate omitted=Pki.certificates(Pki.selfSigned(rsaPair,neither,1,java.time.Instant.now())).get(0);
            if(omitted.getKeyUsage()!=null||omitted.getExtendedKeyUsage()!=null||omitted.getBasicConstraints()!=-1)
                throw new AssertionError("Self-sign must respect omission");checks++;
            CsrSubject multi=new CsrSubject(Map.of("cn","multi","ku","decipherOnly,digitalSignature,keyAgreement,nonRepudiation,keyEncipherment,cRLSign","eku","serverAuth,emailProtection,codeSigning,clientAuth"));
            Files.writeString(dir.resolve("multi.csr"),Pki.pem("CERTIFICATE REQUEST",Pki.csr(rsaPair,multi,true)));
            X509Certificate custom=Pki.certificates(Pki.selfSigned(rsaPair,multi,1,java.time.Instant.now())).get(0);
            boolean[] bits=custom.getKeyUsage();
            for(int i=0;i<9;i++)if(bits[i]!=List.of(0,1,2,4,6,8).contains(i))throw new AssertionError("Unexpected KU bit "+i);
            if(!new HashSet<>(custom.getExtendedKeyUsage()).equals(Set.of("1.3.6.1.5.5.7.3.1","1.3.6.1.5.5.7.3.2","1.3.6.1.5.5.7.3.3","1.3.6.1.5.5.7.3.4")))
                throw new AssertionError("Custom EKUs not preserved");checks++;
            CsrSubject nonClient=new CsrSubject(Map.of("cn","non-client","ku","keyCertSign, cRLSign","eku","serverAuth"));
            Files.writeString(dir.resolve("non-client.csr"),Pki.pem("CERTIFICATE REQUEST",Pki.csr(rsaPair,nonClient,true)));
            reject("non-client self-sign",()->Pki.selfSigned(rsaPair,nonClient,1,java.time.Instant.now()));
            reject("invalid key usage",()->new CsrSubject(Map.of("cn","alice","ku","unknown")));
            reject("encipher-only without agreement",()->new CsrSubject(Map.of("cn","alice","ku","encipherOnly")));
            reject("invalid extended key usage",()->new CsrSubject(Map.of("cn","alice","eku","unknown")));
            KeyPair other=generator.generateKeyPair();
            reject("TLS raw signature public-key mismatch",()->Pki.checkTlsSigning(new KeyPair(other.getPublic(),pair.getPrivate())));
            Files.writeString(dir.resolve("phone.csr"),Pki.pem("CERTIFICATE REQUEST",Pki.csr(pair,"Alice, CN=literal + ☃")));
            Files.write(dir.resolve("public.der"),pair.getPublic().getEncoded());
            Files.writeString(dir.resolve("updated-username.csr"),Pki.pem("CERTIFICATE REQUEST",Pki.csr(pair,"dan@example.com")));
            Map<String,String> fields=new LinkedHashMap<>(Map.of("cn","alice","ou","Example Test Device","o","Example, CN=literal + ☃","c","us","st","Example State","l","Example City","dns","TEST-DEVICE.home.example., other.home.example, test-device.home.example","email","alice@EXAMPLE.COM"));
            CsrSubject rich=new CsrSubject(fields);
            Files.writeString(dir.resolve("rich.csr"),Pki.pem("CERTIFICATE REQUEST",Pki.csr(pair,rich)));
            if(!rich.get("dns").equals("test-device.home.example, other.home.example")||!rich.get("c").equals("US"))throw new AssertionError("SAN normalization");checks++;
            String[][] invalid={{"ou","x".repeat(65)},{"o","x\ny"},{"c","USA"},{"dns","https://example.com"},{"dns","192.168.1.1"},{"dns","bad_name"},{"dns","*.example.com"},{"dns","é.example"},{"email","bad..name@example.com"},{"email","bad@@example.com"},{"email","alice@bad_name"},{"cn","\ud800"}};
            for(String[] entry:invalid)reject(entry[0]+" invalid value",()->{Map<String,String> bad=new LinkedHashMap<>(fields);bad.put(entry[0],entry[1]);new CsrSubject(bad);});
            reject("too many SANs",()->{Map<String,String> bad=new LinkedHashMap<>(fields);List<String> names=new ArrayList<>();for(int i=0;i<17;i++)names.add("host"+i+".example.com");bad.put("dns",String.join(",",names));new CsrSubject(bad);});
            // Test fixture only: hardware keys are never exported by the app.
            Files.writeString(dir.resolve("fixture-key.pem"),Pki.pem("PRIVATE KEY",pair.getPrivate().getEncoded()));
            reject("empty CN",()->Pki.csr(pair,""));reject("control CN",()->Pki.csr(pair,"x\ny"));
            reject("long CN",()->Pki.csr(pair,"a".repeat(65)));
        } else {
            PublicKey key=KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Files.readAllBytes(dir.resolve("public.der"))));
            byte[] leaf=Files.readAllBytes(dir.resolve("leaf.pem")), ca=Files.readAllBytes(dir.resolve("ca.pem"));
            PublicKey rsaKey=KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Files.readAllBytes(dir.resolve("rsa-public.der"))));
            byte[] rsaLeaf=Files.readAllBytes(dir.resolve("rsa-leaf.pem"));
            if(Pki.clientChain(Pki.join(ca,rsaLeaf),rsaKey).size()!=2)throw new AssertionError("RSA chain ordering or matching");checks++;
            reject("RSA certificate with different key",()->Pki.clientChain(rsaLeaf,key));
            for(String fixture:new String[]{"rsa-encipherment.pem","rsa-no-ku.pem","rsa-mixed-eku.pem","rsa-no-usage.pem"})
                if(Pki.clientChain(Files.readAllBytes(dir.resolve(fixture)),rsaKey).size()==1)checks++;
                else throw new AssertionError("Client-capable RSA certificate rejected: "+fixture);
            byte[] dedicatedLeaf=Files.readAllBytes(dir.resolve("dedicated-rsa.pem"));
            X509Certificate dedicated=Pki.clientChain(dedicatedLeaf,rsaKey).get(0);
            if(dedicated.getKeyUsage()==null||!dedicated.getKeyUsage()[0]||
                    !List.of("1.3.6.1.5.5.7.3.2").equals(dedicated.getExtendedKeyUsage()))
                throw new AssertionError("CSR did not request client-auth usages");
            checks++;
            byte[] bundle=Pki.join(ca,leaf); // Order intentionally reversed.
            if(Pki.clientChain(bundle,key).size()!=2)throw new AssertionError("chain ordering");checks++;
            if(Pki.clientChain(leaf,key).size()!=1)throw new AssertionError("leaf-only enrollment");checks++;
            if(Pki.clientChain(Files.readAllBytes(dir.resolve("chain.p7b")),key).size()!=2)throw new AssertionError("PKCS7");checks++;
            if(Pki.clientChain(Files.readAllBytes(dir.resolve("leaf.der")),key).size()!=1)throw new AssertionError("DER");checks++;
            PublicKey wrong=KeyPairGenerator.getInstance("EC").generateKeyPair().getPublic();
            Pki.Attestation attestation=Pki.attestation(Pki.certificates(Files.readAllBytes(dir.resolve("attested.pem"))).get(0));
            if(attestation.attestationLevel!=2 || attestation.keymasterLevel!=2 || !Arrays.equals(attestation.challenge,new byte[]{1,2,3}))throw new AssertionError("attestation parser");checks++;
            reject("expired",()->Pki.clientChain(Files.readAllBytes(dir.resolve("expired.pem")),key));
            reject("key mismatch",()->Pki.clientChain(bundle,wrong));
            reject("duplicate leaf",()->Pki.clientChain(Pki.join(leaf,leaf),key));
            reject("wrong EKU",()->Pki.clientChain(Files.readAllBytes(dir.resolve("server-only.pem")),key));
            reject("wrong usage",()->Pki.clientChain(Files.readAllBytes(dir.resolve("wrong-usage.pem")),key));
            reject("CA as leaf",()->Pki.clientChain(ca,Pki.certificates(ca).get(0).getPublicKey()));
            reject("unrelated chain",()->Pki.clientChain(Pki.join(leaf,Files.readAllBytes(dir.resolve("other-ca.pem"))),key));
            reject("PEM private key",()->Pki.certificates(Files.readAllBytes(dir.resolve("fixture-key.pem"))));
            if(Pki.certificates(Pki.join("Certificate:\n  Data: explanatory CA output\n".getBytes(),leaf,"End of certificate report\n".getBytes())).size()!=1)throw new AssertionError("Verbose CRT");checks++;
            if(Pki.certificates(Files.readAllBytes(dir.resolve("chain-pem.p7b"))).size()!=2)throw new AssertionError("PEM PKCS7");checks++;
            reject("private key following certificate",()->Pki.certificates(Pki.join(leaf,Files.readAllBytes(dir.resolve("fixture-key.pem")))));
            reject("unterminated certificate",()->Pki.certificates("-----BEGIN CERTIFICATE-----\nAAAA".getBytes()));
            long start=System.nanoTime();
            reject("large malformed PEM",()->Pki.certificates(("-----BEGIN CERTIFICATE-----\n"+" ".repeat(900000)+"!\n-----END CERTIFICATE-----\n").getBytes()));
            if(System.nanoTime()-start>2_000_000_000L)throw new AssertionError("PEM parser exceeded two-second bound");checks++;
            reject("malformed DER",()->Pki.certificates(new byte[]{0x30,(byte)0x80}));
            X509Certificate issued=Pki.certificates(leaf).get(0);
            X509Certificate hardware=Pki.certificates(Files.readAllBytes(dir.resolve("attested.pem"))).get(0);
            if(!Pki.isP256(issued.getPublicKey()))throw new AssertionError("P-256 not recognized");checks++;
            if(!Pki.attestationRequiredForImport(hardware,issued))throw new AssertionError("First install can erase evidence");checks++;
            if(Pki.attestationRequiredForImport(issued,issued))throw new AssertionError("Renewal requires unavailable original evidence");checks++;
            reject("attestation imported as end entity",()->Pki.attestationRequiredForImport(issued,hardware));
            byte[] extension=hardware.getExtensionValue("1.3.6.1.4.1.11129.2.1.17");
            reject("outer attestation trailing bytes",()->Pki.parseAttestation(Pki.join(extension,new byte[]{0})));
            byte[] desc=new Pki.DerReader(extension).read(4);
            reject("inner attestation trailing bytes",()->Pki.parseAttestation(Pki.der(4,Pki.join(desc,new byte[]{0}))));
            byte[] contents=new Pki.DerReader(desc).read(0x30);
            reject("sequence attestation trailing bytes",()->Pki.parseAttestation(Pki.der(4,Pki.der(0x30,Pki.join(contents,new byte[]{0})))));
            reject("non-minimal DER length",()->Pki.parseAttestation(Pki.join(new byte[]{4,(byte)0x81,(byte)desc.length},desc)));
            reject("missing attestation",()->Pki.attestation(Pki.certificates(leaf).get(0)));
            reject("file bound",()->Pki.readBounded(new java.io.ByteArrayInputStream(new byte[17]),16));
            reject("invalid hex",()->Pki.hex("zz"));
            if(!Arrays.equals(Pki.hex("01aB"),new byte[]{1,(byte)171}))throw new AssertionError("hex");checks++;
        }
        System.out.println("Passed "+checks+" "+args[0]+" checks");
    }
}
