package dev.keybound.app;

import java.util.ArrayList;
import java.util.List;

/** Describes the planned output without claiming a CA has issued it. */
final class CertificateStructure {
    record Node(String name, String value, String help, List<Node> children) {}

    private static Node node(String name,String value,String help,Node... children){
        return new Node(name,value,help,List.of(children));
    }

    private static Node namedSubject(CsrSubject subject){
        String[] names={"Common name (CN)","Organizational unit (OU)","Organization (O)","Country (C)","State or province (ST)","Locality (L)"};
        String[] help={"The sign-in username this client identity represents.","An optional team or device description.",
            "The organization associated with the identity.","The two-letter country code.","The state, province, or region.","The city or locality."};
        List<Node> items=new ArrayList<>();
        for(int i=0;i<names.length;i++){
            String value=subject.get(CsrSubject.KEYS[i]);
            items.add(node(names[i],value.isEmpty()?"Not entered":value,help[i]));
        }
        return new Node("Subject","","The identity associated with the public key. A CA can change the requested name.",List.copyOf(items));
    }

    private static Node publicKey(){
        return node("Subject public key info","","The public half of your key. The private key is not included.",
            node("Public key algorithm","From your key","Identifies the public key type and any algorithm parameters."),
            node("Public key","From your key","The public data a server uses to verify signatures from this identity."));
    }

    private static Node extensions(CsrSubject subject,boolean self,boolean request){
        boolean names=!subject.get("dns").isEmpty()||!subject.get("email").isEmpty();
        return node(request?"Requested extensions":"Extensions","",
            request?"Optional certificate settings carried in the CSR. The CA makes the final decision.":
            "Additional constraints and identity information. A CA may add its own extensions, including private OIDs.",
            node("Subject alternative name",request||self?(names?"From the form":"Not included"):"Decided by CA",
                "Additional identities bound to the public key, which can include multiple entries of the same type.",
                node("DNS names",subject.get("dns").isEmpty()?"None requested":subject.get("dns"),"Hostnames entered on the fields page."),
                node("Email addresses",subject.get("email").isEmpty()?"None requested":subject.get("email"),"Email addresses entered on the fields page.")),
            node("Basic constraints",self?"CA: false":request?"Not requested":"Decided by CA","Whether this certificate may issue other certificates. Keybound creates client certificates, not CA certificates."),
            node("Key usage",self?"digitalSignature":request?"digitalSignature for dedicated client keys":"Decided by CA",
                "The operations the certificate permits. Keybound restricts dedicated signing-key requests to digital signatures."),
            node("Extended key usage",self?"clientAuth":request?"clientAuth for dedicated client keys":"Decided by CA",
                "The protocol roles the certificate permits, such as TLS client authentication."),
            node("Other extensions",self||request?"Not set by Keybound":"Decided by CA",
                "Each extension has an OID, a critical flag, and a typed value.",
                node("Authority key identifier","","Helps identify the issuer key that signed the certificate."),
                node("Subject key identifier","","Helps identify the public key in this certificate."),
                node("Certificate policies","","Identifies policies under which the certificate was issued."),
                node("Policy mappings","","Maps equivalent policies between issuers; used in CA certificates."),
                node("Issuer alternative name","","Alternative names for the certificate issuer."),
                node("Subject directory attributes","","Additional directory attributes associated with the subject."),
                node("Name constraints","","Limits the names a subordinate CA can certify."),
                node("Policy constraints","","Limits policy processing below a CA."),
                node("CRL distribution points","","Locations of certificate revocation lists."),
                node("Inhibit anyPolicy","","Limits use of the catch-all certificate policy in a chain."),
                node("Freshest CRL","","Locations of changes to a certificate revocation list."),
                node("Authority information access","","Where to fetch issuer information or query revocation status."),
                node("Subject information access","","How to reach services or information operated by the subject."),
                node("Private extensions","","Issuer-defined extensions use their own OIDs. This wizard does not emit arbitrary extension data.")));
    }

    static Node installed(java.security.cert.X509Certificate cert) throws Exception{
        java.util.Set<String> critical=cert.getCriticalExtensionOIDs();
        java.util.Set<String> optional=cert.getNonCriticalExtensionOIDs();
        java.util.Set<String> oids=new java.util.TreeSet<>();
        if(critical!=null)oids.addAll(critical);
        if(optional!=null)oids.addAll(optional);
        List<Node> extensions=new ArrayList<>();
        for(String oid:oids){
            String label=switch(oid){
                case "2.5.29.17" -> "Subject alternative names";
                case "2.5.29.19" -> "Basic constraints";
                case "2.5.29.15" -> "Key usage";
                case "2.5.29.37" -> "Extended key usage";
                case "2.5.29.14" -> "Subject key identifier";
                case "2.5.29.35" -> "Authority key identifier";
                case "2.5.29.31" -> "CRL distribution points";
                case "2.5.29.32" -> "Certificate policies";
                case "1.3.6.1.5.5.7.1.1" -> "Authority information access";
                default -> "Extension "+oid;
            };
            boolean isCritical=critical!=null&&critical.contains(oid);
            String detail=switch(oid){
                case "2.5.29.17" -> cert.getSubjectAlternativeNames().stream().map(n->{
                    int kind=(Integer)n.get(0);
                    Object value=n.get(1);
                    String prefix=switch(kind){case 1->"Email";case 2->"DNS";case 4->"Directory";case 6->"URI";case 7->"IP";default->"Type "+kind;};
                    return prefix+": "+(value instanceof byte[] bytes?Pki.hexString(bytes):value);
                }).collect(java.util.stream.Collectors.joining("\n"));
                case "2.5.29.19" -> cert.getBasicConstraints()<0?"CA: false":"CA: true (path length "+cert.getBasicConstraints()+")";
                case "2.5.29.15" -> keyUsage(cert.getKeyUsage());
                case "2.5.29.37" -> cert.getExtendedKeyUsage().stream().map(v->switch(v){
                    case "1.3.6.1.5.5.7.3.1" -> "serverAuth";
                    case "1.3.6.1.5.5.7.3.2" -> "clientAuth";
                    default -> v;
                }).collect(java.util.stream.Collectors.joining(", "));
                default -> bytesSummary(cert.getExtensionValue(oid));
            };
            extensions.add(node(label,detail,"Extension "+oid+(isCritical?" is critical: an application must understand it.":" is not critical.")));
        }
        byte[] signature=cert.getSignature();
        return node("Installed certificate","","These are actual values parsed from the certificate.",
            node("Version","v"+cert.getVersion(),"The installed X.509 format version."),
            node("Serial number","0x"+cert.getSerialNumber().toString(16),"The issuer-assigned certificate identifier."),
            node("Issuer",cert.getIssuerX500Principal().getName(),"The distinguished name of the certificate signer."),
            node("Validity","","The interval encoded in the certificate.",
                node("Not before",cert.getNotBefore().toInstant().toString(),"The earliest time the certificate is valid."),
                node("Not after",cert.getNotAfter().toInstant().toString(),"The certificate expiration timestamp.")),
            node("Subject",cert.getSubjectX500Principal().getName(),"The name bound to the installed key."),
            node("Subject public key info",Pki.keyLabel(cert.getPublicKey()),"The public half of the identity key.",
                node("SHA-256 fingerprint",Pki.fingerprint(cert.getPublicKey()),"A fingerprint of the encoded public key, not of the whole certificate.")),
            node("Issuer unique ID",uniqueId(cert.getIssuerUniqueID()),"An optional legacy issuer identifier encoded in the certificate."),
            node("Subject unique ID",uniqueId(cert.getSubjectUniqueID()),"An optional legacy subject identifier encoded in the certificate."),
            new Node("Extensions",extensions.isEmpty()?"None":extensions.size()+" present","Only extensions actually installed are listed here.",List.copyOf(extensions)),
            node("Signature algorithm",cert.getSigAlgName()+" ("+cert.getSigAlgOID()+")","The algorithm used by the issuer to sign the certificate."),
            node("Signature value",bytesSummary(signature),"The encoded issuer signature over the certificate data."));
    }
    private static String bytesSummary(byte[] bytes){
        if(bytes==null)return "Not present";
        int shown=Math.min(48,bytes.length);
        return bytes.length+" bytes · "+Pki.hexString(java.util.Arrays.copyOf(bytes,shown))+(shown<bytes.length?"…":"");
    }
    private static String uniqueId(boolean[] bits){
        if(bits==null)return "Not present";
        StringBuilder out=new StringBuilder();
        for(boolean bit:bits)out.append(bit?'1':'0');
        return out.toString();
    }
    private static String keyUsage(boolean[] bits){
        if(bits==null)return "Not present";
        String[] names={"digitalSignature","nonRepudiation","keyEncipherment","dataEncipherment","keyAgreement","keyCertSign","cRLSign","encipherOnly","decipherOnly"};
        List<String> set=new ArrayList<>();
        for(int i=0;i<bits.length;i++)if(bits[i])set.add(i<names.length?names[i]:"bit "+i);
        return set.isEmpty()?"No usages set":String.join(", ",set);
    }
    static Node request(CsrSubject subject){
        return node("Certificate signing request (PKCS #10)","","A signed request to a CA. It is not a certificate.",
            node("Request data","","The portion signed by the key being enrolled.",
                node("Request version","0","The PKCS #10 request format version, separate from the certificate version."),
                namedSubject(subject),publicKey(),
                node("Attributes","","Optional data sent to the CA. This is where the extension request lives.",extensions(subject,false,true))),
            node("Signature algorithm","From your key","Identifies the algorithm and parameters used to sign the request."),
            node("Signature value","Computed at creation","Proves the request was signed by the private key corresponding to the public key."));
    }

    static Node certificate(CsrSubject subject,boolean self,String days){
        String signer=self?"From your key":"Decided by CA";
        return node(self?"Self-signed X.509 certificate":"Issued X.509 certificate (preview)","",
            self?"Keybound signs this certificate with your identity’s key. Your server must explicitly trust it.":"This is the expected structure, not an issued certificate. The CA may change requested fields.",
            node("Certificate data (TBSCertificate)","","The fields covered by the certificate signature.",
                node("Version",self?"v3":"Decided by CA","X.509 format version. Extensions require v3."),
                node("Serial number",self?"Generated at creation":"Assigned by CA","An issuer-assigned identifier for this certificate, not an Android device serial."),
                node("Signature algorithm in signed data",signer,"Identifies the signing algorithm inside the signed part. It must match the outer signature algorithm."),
                node("Issuer",self?"Same as subject":"Assigned by CA","The distinguished name of whoever signs the certificate."),
                node("Validity",self?"Set at creation":"Decided by CA","The time interval during which the certificate is valid.",
                    node("Not before",self?"Generated at creation":"Assigned by CA","The earliest time at which the certificate is valid."),
                    node("Not after",self?days+" days after creation":"Assigned by CA","Expiration time. In self-signed mode change the duration on Review.")),
                namedSubject(subject),publicKey(),
                node("Issuer unique ID",self?"Not included":"Normally omitted","An optional legacy identifier. It is not the authority key identifier extension."),
                node("Subject unique ID",self?"Not included":"Normally omitted","An optional legacy identifier. It is not the subject key identifier extension."),
                extensions(subject,self,false)),
            node("Outer signature algorithm",signer,"Identifies the algorithm and parameters used to verify the certificate signature."),
            node("Signature value",self?"Computed at creation":"Signed by CA","The issuer’s signature over the certificate data."));
    }
}
