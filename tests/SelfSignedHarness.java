package dev.keybound.app;

import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.*;

public final class SelfSignedHarness {
    private static void reject(Runnable operation){
        try{operation.run();}catch(IllegalArgumentException expected){return;}
        throw new AssertionError("Accepted invalid issuer field.");
    }
    public static void main(String[] args) throws Exception {
        CsrSubject subject=new CsrSubject(Map.of("cn","alice","o","Example, Inc.","dns","host.example","email","alice@example.com"));
        Instant now=Instant.now();
        for(String type:List.of("RSA","EC","Ed25519")){
            KeyPairGenerator generator=KeyPairGenerator.getInstance(type);
            if(type.equals("RSA"))generator.initialize(2048);
            if(type.equals("EC"))generator.initialize(new ECGenParameterSpec("secp384r1"));
            KeyPair pair=generator.generateKeyPair();
            byte[] encoded=Pki.selfSigned(pair,subject,365,now);
            X509Certificate cert=Pki.clientChain(encoded,pair.getPublic()).get(0);
            if(!cert.getIssuerX500Principal().equals(cert.getSubjectX500Principal())||
                cert.getBasicConstraints()!=-1||!cert.getKeyUsage()[0]||
                !List.of("1.3.6.1.5.5.7.3.2").equals(cert.getExtendedKeyUsage())||
                cert.getSubjectAlternativeNames().size()!=2||
                cert.getNotAfter().toInstant().getEpochSecond()!=now.plusSeconds(365*86400L).getEpochSecond())
                throw new AssertionError("Wrong self-signed certificate profile: "+type);
            Files.writeString(Path.of(args[0],"self-"+type+".pem"),Pki.pem("CERTIFICATE",encoded));
        }
        KeyPair pair=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        CsrSubject overrides=new CsrSubject(Map.of("cn","test","serial","7f"+"ff".repeat(19),"not_before","2020-01-02"));
        byte[] customized=Pki.selfSigned(pair,overrides,1,now);
        X509Certificate parsed=Pki.clientChain(customized,pair.getPublic()).get(0);
        if(parsed.getSerialNumber().bitLength()!=159||!parsed.getNotBefore().toInstant().equals(Instant.parse("2020-01-02T00:00:00Z"))
            ||parsed.getNotAfter().toInstant().getEpochSecond()!=now.plusSeconds(86400).getEpochSecond()
            ||!Arrays.equals(Pki.csr(pair,overrides,true),Pki.csr(pair,CsrSubject.commonName("test"),true)))
            throw new AssertionError("Incorrect issuer fields or issuer fields leaked into CSR.");
        Files.writeString(Path.of(args[0],"self-custom.pem"),Pki.pem("CERTIFICATE",customized));
        for(String bad:List.of("00","80"+"00".repeat(19),"f".repeat(41),"0x12","-1"))
            reject(()->new CsrSubject(Map.of("cn","test","serial",bad)));
        for(String bad:List.of("2024-02-30","0000-01-01","2026-1-01","2026-01-01Z"))
            reject(()->new CsrSubject(Map.of("cn","test","not_before",bad)));
        boolean futureRejected=false;
        String future=now.atOffset(java.time.ZoneOffset.UTC).toLocalDate().plusDays(2).toString();
        try{Pki.selfSigned(pair,new CsrSubject(Map.of("cn","test","not_before",future)),1,now);}
        catch(IllegalArgumentException expected){futureRejected=true;}
        if(!futureRejected)throw new AssertionError("Accepted a future Not before date.");
        System.out.println("Passed self-signed RSA, P-384, and Ed25519 certificate profile, key, and issuer-field checks.");
    }
}
