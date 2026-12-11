package dev.keybound.app;

import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.*;

public final class SelfSignedHarness {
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
        System.out.println("Passed self-signed RSA, P-384, and Ed25519 certificate profile and key checks.");
    }
}
