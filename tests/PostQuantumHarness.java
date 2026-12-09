package dev.keybound.app;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import org.bouncycastle.jce.provider.BouncyCastleProvider;

/** Desktop-provider fixture only; production Android keys are generated through KeyChain. */
public final class PostQuantumHarness {
    public static void main(String[] args) throws Exception {
        Security.addProvider(new BouncyCastleProvider());
        KeyPairGenerator pq=KeyPairGenerator.getInstance("ML-DSA-65","BC");
        KeyPair keys=pq.generateKeyPair();
        if(!Pki.isMlDsa65(keys.getPublic()))throw new AssertionError("Wrong key algorithm");
        Path dir=Path.of(args[0]);
        if(args.length>1){
            var chain=Pki.clientChain(Files.readAllBytes(dir.resolve("pq-client.pem")),
                KeyFactory.getInstance("ML-DSA-65","BC").generatePublic(
                    new java.security.spec.X509EncodedKeySpec(Files.readAllBytes(dir.resolve("pq.spki")))));
            if(chain.size()!=2)throw new AssertionError("Expected leaf and CA");
            System.out.println("Passed imported ML-DSA-65 client certificate and chain validation");
            return;
        }
        CsrSubject subject=new CsrSubject(Map.of("cn","keybound-pq","dns","device.example.test"));
        for(int variant:new int[]{44,65,87}){
            String name="ML-DSA-"+variant;
            KeyPair additional=KeyPairGenerator.getInstance(name,"BC").generateKeyPair();
            if(!name.equals(Pki.mlDsaName(additional.getPublic())))throw new AssertionError("Wrong label "+name);
            byte[] encoded=Pki.csr(additional,subject);
            Files.writeString(dir.resolve(name+".csr"),Pki.pem("CERTIFICATE REQUEST",encoded),StandardCharsets.US_ASCII);
            Pki.DerReader seq=new Pki.DerReader(new Pki.DerReader(encoded).read(0x30));
            seq.read(0x30);
            Pki.DerReader aid=new Pki.DerReader(seq.read(0x30));
            if(!Arrays.equals(aid.read(0x06),Pki.hex("6086480165030403"+(variant==44?"11":variant==65?"12":"13")))||aid.offset!=aid.bytes.length)
                throw new AssertionError("Wrong signature OID or nonempty parameters for "+name);
        }
        byte[] request=Pki.csr(keys,subject);
        Files.writeString(dir.resolve("pq.csr"),Pki.pem("CERTIFICATE REQUEST",request),StandardCharsets.US_ASCII);
        Files.write(dir.resolve("pq.spki"),keys.getPublic().getEncoded());
        Pki.DerReader csr=new Pki.DerReader(new Pki.DerReader(request).read(0x30));
        csr.read(0x30);
        Pki.DerReader alg=new Pki.DerReader(csr.read(0x30));
        if(!Arrays.equals(alg.read(0x06),Pki.hex("608648016503040312"))||alg.offset!=alg.bytes.length)
            throw new AssertionError("Wrong CSR signature OID or nonempty parameters");
        try{ Pki.csr(new KeyPair(keys.getPublic(),pq.generateKeyPair().getPrivate()),subject);
             throw new AssertionError("Accepted mismatching key");
        }catch(GeneralSecurityException expected){}
        KeyPairGenerator ec=KeyPairGenerator.getInstance("EC");
        ec.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        if(!"SHA256withECDSA".equals(Pki.signatureAlgorithm(ec.generateKeyPair().getPublic())))
            throw new AssertionError("EC dispatch changed");
        System.out.println("Passed ML-DSA-65 CSR algorithm, absent parameters, mismatched-key rejection and EC dispatch");
    }
}
