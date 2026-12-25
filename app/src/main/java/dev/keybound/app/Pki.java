package dev.keybound.app;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.*;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.util.*;

/** Small PKCS#10 encoder; delegates every signature and certificate operation to JCA. */
public final class Pki {
    private Pki() {}
    static final String ML_DSA_65 = "ML-DSA-65";
    private static byte[] mlDsaOid(String name) {
        switch(name){
            case "ML-DSA-44": return hex("608648016503040311");
            case "ML-DSA-65": return hex("608648016503040312");
            case "ML-DSA-87": return hex("608648016503040313");
            default: throw new IllegalArgumentException(name);
        }
    }
    static String mlDsaName(PublicKey key) throws CertificateException {
        DerReader spki = new DerReader(new DerReader(key.getEncoded()).read(0x30));
        DerReader alg = new DerReader(spki.read(0x30));
        byte[] oid=alg.read(0x06);
        String[] names={"ML-DSA-44","ML-DSA-65","ML-DSA-87"};
        int[] size={1312,1952,2592};
        for(int i=0;i<names.length;i++){
            if(!Arrays.equals(oid,mlDsaOid(names[i])))continue;
            byte[] bits=spki.read(0x03);
            if(alg.offset!=alg.bytes.length||bits.length!=size[i]+1||bits[0]!=0||spki.offset!=spki.bytes.length)
                throw new CertificateException("Invalid "+names[i]+" SubjectPublicKeyInfo.");
            return names[i];
        }
        return null;
    }
    static boolean isMlDsa65(PublicKey key) throws CertificateException {
        return ML_DSA_65.equals(mlDsaName(key));
    }
    private static final byte[] ED25519_OID=hex("2b6570");
    static boolean isEd25519(PublicKey key) throws CertificateException {
        DerReader spki=new DerReader(new DerReader(key.getEncoded()).read(0x30));
        DerReader alg=new DerReader(spki.read(0x30));
        if(!Arrays.equals(alg.read(0x06),ED25519_OID))return false;
        byte[] bits=spki.read(0x03);
        if(alg.offset!=alg.bytes.length||bits.length!=33||bits[0]!=0||spki.offset!=spki.bytes.length)
            throw new CertificateException("Invalid Ed25519 SubjectPublicKeyInfo.");
        return true;
    }
    static boolean isRsa(PublicKey key) {
        return key instanceof RSAPublicKey && "RSA".equalsIgnoreCase(key.getAlgorithm());
    }
    static boolean isRsa2048(PublicKey key) {
        return isRsa(key)&&((RSAPublicKey)key).getModulus().bitLength()==2048
            && java.security.spec.RSAKeyGenParameterSpec.F4.equals(((RSAPublicKey)key).getPublicExponent());
    }
    static String keyLabel(PublicKey key) throws CertificateException {
        if(isRsa(key))return "RSA-"+((RSAPublicKey)key).getModulus().bitLength();
        String pq=mlDsaName(key);
        if(pq!=null)return pq;
        if(isEd25519(key))return "Ed25519";
        if(key instanceof java.security.interfaces.ECPublicKey){
            java.security.spec.ECParameterSpec params=((java.security.interfaces.ECPublicKey)key).getParams();
            if(params!=null)return "P-"+params.getCurve().getField().getFieldSize();
        }
        return key.getAlgorithm();
    }
    static String signatureAlgorithm(PublicKey key) throws GeneralSecurityException {
        if (isRsa(key)) return "SHA256withRSA";
        String pq=mlDsaName(key);
        if(pq!=null)return pq;
        if(isEd25519(key))return "Ed25519";
        if ("EC".equalsIgnoreCase(key.getAlgorithm())) return "SHA256withECDSA";
        throw new GeneralSecurityException("Unsupported identity key: " + key.getAlgorithm());
    }
    static byte[] signAndVerify(KeyPair pair, byte[] data) throws GeneralSecurityException {
        String algorithm = signatureAlgorithm(pair.getPublic());
        Signature signer = Signature.getInstance(algorithm);
        signer.initSign(pair.getPrivate()); signer.update(data);
        byte[] signature = signer.sign();
        Signature verifier = Signature.getInstance(algorithm);
        verifier.initVerify(pair.getPublic()); verifier.update(data);
        if (!verifier.verify(signature)) throw new GeneralSecurityException("Identity signature self-verification failed.");
        return signature;
    }
    private static final String ATTESTATION_OID = "1.3.6.1.4.1.11129.2.1.17";
    static boolean isP256(PublicKey key){return isCurve(key,"secp256r1");}
    static boolean isCurve(PublicKey key,String curve){
        if(!(key instanceof java.security.interfaces.ECPublicKey))return false;
        // Match the named curve parameters, not just a 256-bit field size.
        try{
            AlgorithmParameters params=AlgorithmParameters.getInstance("EC");
            params.init(new java.security.spec.ECGenParameterSpec(curve));
            java.security.spec.ECParameterSpec expected=params.getParameterSpec(java.security.spec.ECParameterSpec.class);
            java.security.spec.ECParameterSpec actual=((java.security.interfaces.ECPublicKey)key).getParams();
            return actual!=null && expected.getCurve().equals(actual.getCurve())
                && expected.getGenerator().equals(actual.getGenerator()) && expected.getOrder().equals(actual.getOrder())
                && expected.getCofactor()==actual.getCofactor();
        }catch(GeneralSecurityException e){return false;}
    }
    public static void validateCommonName(String commonName) {
        if (commonName.trim().isEmpty() || commonName.codePointCount(0,commonName.length()) > 64 || commonName.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Main name (CN) must contain 1–64 printable characters (X.509).");
    }
    public static byte[] csr(KeyPair pair, String commonName) throws Exception {
        return csr(pair,CsrSubject.commonName(commonName));
    }
    public static byte[] csr(KeyPair pair,CsrSubject subject) throws Exception {
        return csr(pair,subject,false);
    }
    static byte[] csr(KeyPair pair,CsrSubject subject,boolean dedicatedClient) throws Exception {
        byte[] info = der(0x30, join(hex("020100"), subject.subjectDer(), pair.getPublic().getEncoded(), subject.attributesDer(dedicatedClient)));
        return signedSequence(pair,info,signatureIdentifier(pair.getPublic()));
    }
    private static byte[] signatureIdentifier(PublicKey key) throws GeneralSecurityException {
        String pq=mlDsaName(key);
        return isRsa(key) ? hex("300d06092a864886f70d01010b0500")
            : der(0x30,der(0x06,pq!=null?mlDsaOid(pq):isEd25519(key)?ED25519_OID:hex("2a8648ce3d040302")));
    }
    private static byte[] signedSequence(KeyPair pair,byte[] info,byte[] algorithm) throws GeneralSecurityException {
        return der(0x30,join(info,algorithm,der(0x03,join(new byte[]{0},signAndVerify(pair,info)))));
    }
    static byte[] selfSigned(KeyPair pair,CsrSubject subject,int days,java.time.Instant now) throws Exception {
        if(days<1||days>3650)throw new IllegalArgumentException("Enter 1 to 3650 days.");
        java.math.BigInteger selectedSerial=CsrSubject.serialNumber(subject.get("serial"));
        byte[] serial;
        if(selectedSerial==null){
            serial=new byte[20];new SecureRandom().nextBytes(serial);
            serial[0]=(byte)((serial[0]&0x3f)|0x40); // positive, nonzero, at most 20 octets
        }else serial=selectedSerial.toByteArray();
        java.time.Instant selectedStart=CsrSubject.notBeforeDate(subject.get("not_before"));
        if(selectedStart==null)selectedStart=now.minusSeconds(300);
        if(selectedStart.isAfter(now))throw new IllegalArgumentException("Not before cannot be in the future.");
        byte[] name=subject.subjectDer(),algorithm=signatureIdentifier(pair.getPublic());
        byte[] validity=der(0x30,join(certificateTime(selectedStart),certificateTime(now.plusSeconds(days*86400L))));
        // Critical CA=false and the selected client-compatible certificate usages.
        byte[] extensions=subject.extensionsDer(true,true);
        byte[] tbs=der(0x30,join(hex("a003020102"),der(0x02,serial),algorithm,name,validity,name,
            pair.getPublic().getEncoded(),der(0xa3,extensions)));
        byte[] encoded=signedSequence(pair,tbs,algorithm);
        clientChain(encoded,pair.getPublic());
        return encoded;
    }
    private static byte[] certificateTime(java.time.Instant instant){
        java.time.ZonedDateTime date=instant.atZone(java.time.ZoneOffset.UTC);
        boolean utc=date.getYear()>=1950&&date.getYear()<2050;
        String format=utc?"uuMMddHHmmss'Z'":"uuuuMMddHHmmss'Z'";
        return der(utc?0x17:0x18,java.time.format.DateTimeFormatter.ofPattern(format,Locale.ROOT)
            .format(date).getBytes(StandardCharsets.US_ASCII));
    }
    static void checkRsaTlsSigning(KeyPair pair) throws GeneralSecurityException {
        byte[] message=new byte[96];new SecureRandom().nextBytes(message);
        Signature signer=rsaPssSha256();
        signer.initSign(pair.getPrivate());signer.update(message);byte[] signed=signer.sign();
        Signature verifier=rsaPssSha256();
        verifier.initVerify(pair.getPublic());verifier.update(message);
        if(!verifier.verify(signed))throw new GeneralSecurityException("RSA-PSS SHA-256 verification failed.");
    }
    // Nonce probe only. Exercise the same private-key cipher interface as the
    // Conscrypt PSS bridge, then check the result using only the public key.
    static void checkRsaRawBridge(KeyPair pair) throws GeneralSecurityException {
        RSAPublicKey publicKey=(RSAPublicKey)pair.getPublic();
        byte[] nonce=new byte[32];new SecureRandom().nextBytes(nonce);
        byte[] block=new byte[(publicKey.getModulus().bitLength()+7)/8];
        System.arraycopy(nonce,0,block,block.length-nonce.length,nonce.length);
        javax.crypto.Cipher cipher=javax.crypto.Cipher.getInstance("RSA/ECB/NoPadding");
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE,pair.getPrivate());
        byte[] result=cipher.doFinal(block);
        java.math.BigInteger recovered=new java.math.BigInteger(1,result).modPow(publicKey.getPublicExponent(),publicKey.getModulus());
        if(result.length!=block.length||!recovered.equals(new java.math.BigInteger(1,block)))
            throw new GeneralSecurityException("Raw RSA compatibility check did not verify.");
    }
    static byte[] rsaSha256DigestInfo(byte[] message) throws GeneralSecurityException {
        return join(hex("3031300d060960864801650304020105000420"),MessageDigest.getInstance("SHA-256").digest(message));
    }
    static void checkRsaPkcs1Prehashed(KeyPair pair,boolean cipherBridge) throws GeneralSecurityException {
        byte[] message=new byte[96];new SecureRandom().nextBytes(message);
        byte[] digestInfo=rsaSha256DigestInfo(message),signed;
        if(cipherBridge){
            javax.crypto.Cipher cipher=javax.crypto.Cipher.getInstance("RSA/ECB/PKCS1Padding");
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE,pair.getPrivate());
            signed=cipher.doFinal(digestInfo);
        }else{
            Signature signer=Signature.getInstance("NONEwithRSA");
            signer.initSign(pair.getPrivate());signer.update(digestInfo);signed=signer.sign();
        }
        Signature verifier=Signature.getInstance("SHA256withRSA");
        verifier.initVerify(pair.getPublic());verifier.update(message);
        if(!verifier.verify(signed))throw new GeneralSecurityException("Prehashed RSA PKCS#1 SHA-256 verification failed.");
    }
    private static Signature rsaPssSha256() throws GeneralSecurityException {
        try { return Signature.getInstance("SHA256withRSA/PSS"); }
        catch(NoSuchAlgorithmException unavailable) {
            Signature signature=Signature.getInstance("RSASSA-PSS");
            signature.setParameter(new PSSParameterSpec("SHA-256","MGF1",MGF1ParameterSpec.SHA256,32,1));
            return signature;
        }
    }
    /** Exercise the prehashed ECDSA operation used by Android TLS, not just CSR signing. */
    public static void checkTlsSigning(KeyPair pair) throws GeneralSecurityException {
        byte[] message=new byte[96];new SecureRandom().nextBytes(message);
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(message);
        Signature raw=Signature.getInstance("NONEwithECDSA");
        raw.initSign(pair.getPrivate());raw.update(digest);byte[] signed=raw.sign();
        Signature verifier=Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(pair.getPublic());verifier.update(message);
        if(!verifier.verify(signed))throw new GeneralSecurityException("Prehashed ECDSA verification failed.");
    }
    public static String pem(String type, byte[] bytes) {
        return "-----BEGIN " + type + "-----\n" + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(bytes) + "\n-----END " + type + "-----\n";
    }
    public static String pemChain(List<? extends java.security.cert.Certificate> chain) throws Exception {
        StringBuilder result = new StringBuilder();
        for (java.security.cert.Certificate c : chain) result.append(pem("CERTIFICATE", c.getEncoded()));
        return result.toString();
    }
    public static List<X509Certificate> certificates(byte[] bytes) throws Exception {
        if (bytes.length == 0 || bytes.length > 1024 * 1024) throw new CertificateException("Certificate file must be between 1 byte and 1 MiB.");
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        List<X509Certificate> result = new ArrayList<>();
        String text = new String(bytes, StandardCharsets.US_ASCII);
        if (text.contains("-----BEGIN")) {
            // A single pass avoids regex backtracking on malformed PEM. CA tools often
            // put explanatory text before a certificate; only PEM object types are restricted.
            String label=null;StringBuilder encoded=new StringBuilder();int blocks=0;
            try(BufferedReader reader=new BufferedReader(new StringReader(text))){
                String line;
                while((line=reader.readLine())!=null){
                    String trimmed=line.trim();
                    if(label==null){
                        if(trimmed.startsWith("-----BEGIN ")&&trimmed.endsWith("-----")){
                            label=trimmed.substring(11,trimmed.length()-5);
                            if(!label.equals("CERTIFICATE")&&!label.equals("PKCS7"))throw new CertificateException("Only CERTIFICATE or PKCS7 blocks are accepted. Private keys are never imported.");
                            if(++blocks>12)throw new CertificateException("Supply at most 12 PEM blocks.");
                            encoded.setLength(0);
                        }else if(trimmed.contains("-----BEGIN")||trimmed.contains("-----END"))throw new CertificateException("Malformed PEM boundary.");
                    }else if(trimmed.equals("-----END "+label+"-----")){
                        byte[] der;
                        try{der=Base64.getDecoder().decode(encoded.toString());}catch(IllegalArgumentException e){throw new CertificateException("Invalid PEM base64.",e);}
                        ByteArrayInputStream input=new ByteArrayInputStream(der);
                        if(label.equals("CERTIFICATE"))result.add((X509Certificate)factory.generateCertificate(input));
                        else for(java.security.cert.Certificate certificate:factory.generateCertificates(input))result.add((X509Certificate)certificate);
                        if(input.available()!=0)throw new CertificateException("Trailing data inside PEM block.");
                        if(result.size()>12)throw new CertificateException("Supply at most 12 X.509 certificates.");
                        label=null;
                    }else{
                        for(int i=0;i<line.length();i++){
                            char c=line.charAt(i);
                            if(c==' '||c=='\t'||c=='\r'||c=='\n'||c=='\f')continue;
                            if(!((c>='A'&&c<='Z')||(c>='a'&&c<='z')||(c>='0'&&c<='9')||c=='+'||c=='/'||c=='='))throw new CertificateException("Invalid character or boundary in PEM block.");
                            encoded.append(c);
                        }
                    }
                }
            }
            if(label!=null)throw new CertificateException("Unterminated PEM block.");
        }else{
            ByteArrayInputStream input=new ByteArrayInputStream(bytes);
            for(java.security.cert.Certificate c:factory.generateCertificates(input))result.add((X509Certificate)c);
            if(input.available()!=0)throw new CertificateException("Trailing data in certificate file.");
        }
        if (result.isEmpty() || result.size() > 12) throw new CertificateException("Supply 1–12 X.509 certificates.");
        return result;
    }
    /** Match the key, order the supplied chain, and validate all supplied links; does not establish CA trust. */
    public static List<X509Certificate> clientChain(byte[] input, PublicKey publicKey) throws Exception {
        List<X509Certificate> remaining = certificates(input);
        X509Certificate leaf = null;
        for (X509Certificate c : remaining) if (Arrays.equals(c.getPublicKey().getEncoded(), publicKey.getEncoded())) {
            if (leaf != null) throw new CertificateException("Multiple certificates match this key. Import one issued identity at a time.");
            leaf = c;
        }
        if (leaf == null) throw new CertificateException("Certificate public key does not match this phone's key.");
        leaf.checkValidity();
        if (leaf.getBasicConstraints() >= 0) throw new CertificateException("Expected a client certificate, not a CA certificate.");
        boolean[] usage = leaf.getKeyUsage();
        if (usage != null && (usage.length == 0 || !usage[0])) throw new CertificateException("Certificate key usage must permit digitalSignature.");
        List<String> eku = leaf.getExtendedKeyUsage();
        if (eku != null && !eku.contains("1.3.6.1.5.5.7.3.2") && !eku.contains("2.5.29.37.0")) throw new CertificateException("Certificate extended key usage must permit clientAuth.");
        List<X509Certificate> ordered = new ArrayList<>(); ordered.add(leaf); remaining.remove(leaf);
        X509Certificate current = leaf;
        while (!remaining.isEmpty()) {
            X509Certificate parent = null;
            for (X509Certificate candidate : remaining) {
                if (!current.getIssuerX500Principal().equals(candidate.getSubjectX500Principal())) continue;
                try { current.verify(candidate.getPublicKey()); } catch (GeneralSecurityException e) { continue; }
                if (parent != null) throw new CertificateException("Ambiguous certificate chain.");
                parent = candidate;
            }
            if (parent == null) throw new CertificateException("Extra certificate or missing intermediate in supplied chain.");
            parent.checkValidity();
            int constraint = parent.getBasicConstraints();
            if (constraint < 0) throw new CertificateException("Issuer is not a CA.");
            int caBelow = ordered.size() - 1;
            if (constraint < caBelow) throw new CertificateException("CA path length constraint exceeded.");
            boolean[] parentUsage = parent.getKeyUsage();
            if (parentUsage != null && (parentUsage.length <= 5 || !parentUsage[5])) throw new CertificateException("Issuer does not permit certificate signing.");
            ordered.add(parent); remaining.remove(parent); current = parent;
        }
        if (current.getIssuerX500Principal().equals(current.getSubjectX500Principal())) current.verify(current.getPublicKey());
        return ordered;
    }
    public static String fingerprint(PublicKey key) throws Exception {
        return hexString(MessageDigest.getInstance("SHA-256").digest(key.getEncoded()));
    }
    public static String hexString(byte[] input) {
        StringBuilder out = new StringBuilder(); for (byte b : input) out.append(String.format(Locale.ROOT, "%02x", b & 255)); return out.toString();
    }
    public static byte[] hex(String text) {
        if (text.length() % 2 != 0 || !text.matches("[0-9a-fA-F]*")) throw new IllegalArgumentException("Challenge must be an even-length hexadecimal string.");
        byte[] result = new byte[text.length()/2];
        for (int i=0; i<result.length; i++) result[i]=(byte)Integer.parseInt(text.substring(i*2, i*2+2),16);
        return result;
    }
    public static final class Attestation {
        public final int attestationLevel, keymasterLevel; public final byte[] challenge;
        Attestation(int a, int k, byte[] c) { attestationLevel=a; keymasterLevel=k; challenge=c; }
    }
    static boolean attestationRequiredForImport(X509Certificate current,X509Certificate replacement) throws CertificateException {
        if(replacement.getExtensionValue(ATTESTATION_OID)!=null)
            throw new CertificateException("Import your CA-issued client certificate, not an Android attestation certificate.");
        // An issued certificate in KeyChain is the durable renewal marker, independently of app storage.
        return current.getExtensionValue(ATTESTATION_OID)!=null;
    }
    /** Parses reported levels only. CA-side attestation trust/revocation verification is separate. */
    public static Attestation attestation(X509Certificate leaf) throws Exception {
        byte[] extension = leaf.getExtensionValue(ATTESTATION_OID);
        if (extension == null) throw new CertificateException("Hardware attestation extension missing.");
        return parseAttestation(extension);
    }
    static Attestation parseAttestation(byte[] extension) throws CertificateException {
        DerReader outer = new DerReader(extension);
        DerReader inner = new DerReader(outer.read(0x04));outer.requireEnd();
        DerReader sequence = new DerReader(inner.read(0x30));inner.requireEnd();
        sequence.read(0x02);
        byte[] a = sequence.read(0x0a); sequence.read(0x02); byte[] k = sequence.read(0x0a);
        byte[] challenge = sequence.read(0x04);
        sequence.read(0x04); // uniqueId, normally empty
        sequence.read(0x30); // software-enforced authorization list; the CA evaluates its contents
        sequence.read(0x30); // hardware-enforced authorization list
        sequence.requireEnd();
        if (a.length != 1 || k.length != 1 || a[0]<0 || a[0]>2 || k[0]<0 || k[0]>2) throw new CertificateException("Invalid attestation security levels.");
        return new Attestation(a[0], k[0], challenge);
    }
    public static byte[] readBounded(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int n;
        while ((n=in.read(buffer))!=-1) { if(n>limit-out.size())throw new IOException("File exceeds size limit."); out.write(buffer,0,n); }
        return out.toByteArray();
    }
    static byte[] der(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); out.write(tag);
        if (content.length < 128) out.write(content.length);
        else { int size=0; for(int n=content.length; n!=0; n>>>=8)size++; out.write(0x80|size); for(int i=size-1;i>=0;i--)out.write(content.length >>> (8*i)); }
        out.write(content,0,content.length); return out.toByteArray();
    }
    static byte[] join(byte[]... chunks) { ByteArrayOutputStream out=new ByteArrayOutputStream(); for(byte[] c:chunks)out.write(c,0,c.length); return out.toByteArray(); }
    static final class DerReader {
        final byte[] bytes; int offset;
        DerReader(byte[] bytes) { this.bytes=bytes; }
        void requireEnd() throws CertificateException {
            if(offset!=bytes.length)throw new CertificateException("Unexpected trailing attestation DER.");
        }
        byte[] read(int expected) throws CertificateException {
            if(offset+2>bytes.length || (bytes[offset++]&255)!=expected)throw new CertificateException("Malformed attestation DER.");
            int length=bytes[offset++]&255;
            if((length&128)!=0) {
                int count=length&127; length=0;
                if(count==0 || count>3 || offset+count>bytes.length)throw new CertificateException("Invalid DER length.");
                if(bytes[offset]==0)throw new CertificateException("Non-minimal DER length.");
                for(int i=0;i<count;i++)length=(length<<8)|(bytes[offset++]&255);
                if(length<128)throw new CertificateException("Non-minimal DER length.");
            }
            if(length>bytes.length-offset)throw new CertificateException("Truncated DER.");
            byte[] result=Arrays.copyOfRange(bytes,offset,offset+length); offset+=length; return result;
        }
    }
}
