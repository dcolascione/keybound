package dev.keybound.app;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public final class CertificateStructureHarness {
    private static Set<String> check(CertificateStructure.Node node) {
        if(node.help()==null||node.help().isBlank())throw new AssertionError("Missing help: "+node.name());
        Set<String> all=new HashSet<>();
        all.add(node.name());
        for(var child:node.children())all.addAll(check(child));
        return all;
    }
    public static void main(String[] args) throws Exception{
        var subject=new CsrSubject(Map.of("cn","preview-user","dns","one.example.org, two.example.org"));
        for(boolean self:new boolean[]{false,true}){
            var cert=CertificateStructure.certificate(subject,self,"365");
            var tbs=cert.children().get(0);
            var expected=Set.of("Version","Serial number","Signature algorithm in signed data","Issuer","Validity",
                "Subject","Subject public key info","Issuer unique ID","Subject unique ID","Extensions");
            var actual=new HashSet<String>();
            for(var node:tbs.children())actual.add(node.name());
            if(!actual.equals(expected)||!check(cert).containsAll(Set.of("Outer signature algorithm","Signature value","Not before","Not after")))
                throw new AssertionError("Certificate structure missing a field");
        }
        var generator=java.security.KeyPairGenerator.getInstance("EC");
        generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        var key=generator.generateKeyPair();
        var der=Pki.selfSigned(key,subject,365,java.time.Instant.now());
        var actual=Pki.certificates(der).get(0);
        var installed=CertificateStructure.installed(actual);
        if(!check(installed).containsAll(Set.of("Version","Serial number","Issuer","Validity","Subject","Extensions","Signature value","Subject alternative names")))
            throw new AssertionError("Installed details missing actual fields");
        var serial=installed.children().stream().filter(n->n.name().equals("Serial number")).findFirst().orElseThrow();
        if(!serial.value().equals("0x"+actual.getSerialNumber().toString(16)))throw new AssertionError("Serial does not match certificate");
        var request=check(CertificateStructure.request(subject));
        if(!request.containsAll(Set.of("Request version","Subject","Subject public key info","Attributes","Signature algorithm","Signature value"))
                ||request.contains("Validity")||request.contains("Serial number"))
            throw new AssertionError("CSR and certificate fields are conflated");
        System.out.println("Passed X.509 and PKCS #10 structure and node-help checks.");
    }
}
