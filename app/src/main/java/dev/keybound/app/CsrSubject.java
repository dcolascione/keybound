package dev.keybound.app;

import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.security.auth.x500.X500Principal;

/** Typed subject fields and SAN requests; no distinguished-name string interpolation. */
public final class CsrSubject {
    public static final String[] KEYS={"cn","ou","o","c","st","l","dns","email","ku","eku","serial","not_before"};
    private final Map<String,String> values;
    public CsrSubject(Map<String,String> input){
        Map<String,String> normalized=new LinkedHashMap<>();
        for(String key:KEYS)normalized.put(key,input.getOrDefault(key,"").trim());
        Pki.validateCommonName(normalized.get("cn"));
        validateText("Username / CN",normalized.get("cn"),64);
        validateText("Device description / OU",normalized.get("ou"),64);
        validateText("Organization",normalized.get("o"),64);
        validateText("State / region",normalized.get("st"),128);
        validateText("City / locality",normalized.get("l"),128);
        String country=normalized.get("c").toUpperCase(Locale.ROOT);
        if(!country.isEmpty()&&!country.matches("[A-Z]{2}"))throw new IllegalArgumentException("Country must be a two-letter code, such as US.");
        normalized.put("c",country);
        List<String> dns=names(normalized.get("dns"),false),email=names(normalized.get("email"),true);
        if(dns.size()+email.size()>16)throw new IllegalArgumentException("Use at most 16 alternative names.");
        normalized.put("dns",String.join(", ",dns));normalized.put("email",String.join(", ",email));
        normalized.put("ku", normalizeUsage("ku",normalized.get("ku")));
        normalized.put("eku", normalizeUsage("eku",normalized.get("eku")));
        serialNumber(normalized.get("serial"));
        notBeforeDate(normalized.get("not_before"));
        values=Collections.unmodifiableMap(normalized);
    }
    static java.math.BigInteger serialNumber(String value){
        if(value.isEmpty())return null;
        if(value.matches("[0-9A-Fa-f]{1,40}")){
            java.math.BigInteger number=new java.math.BigInteger(value,16);
            if(number.signum()>0&&number.bitLength()<=159)return number;
        }
        throw new IllegalArgumentException("Serial number must be positive hex and fit in 159 bits.");
    }
    static java.time.Instant notBeforeDate(String value){
        if(value.isEmpty())return null;
        if(value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")&&!value.startsWith("0000")){
            try{return java.time.LocalDate.parse(value).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();}
            catch(java.time.format.DateTimeParseException ignored){}
        }
        throw new IllegalArgumentException("Enter a valid Not before date as YYYY-MM-DD (UTC).");
    }
    static final String[] KU_VALUES={"digitalSignature","nonRepudiation","keyEncipherment","dataEncipherment","keyAgreement","keyCertSign","cRLSign","encipherOnly","decipherOnly"};
    static final String[] KU_LABELS={"Digital signature","Content commitment (non-repudiation)","Key encipherment","Data encipherment","Key agreement","Certificate signing","CRL signing","Encipher only","Decipher only"};
    static final String[] EKU_VALUES={"clientAuth","serverAuth","codeSigning","emailProtection","timeStamping","OCSPSigning","anyExtendedKeyUsage"};
    static final String[] EKU_LABELS={"TLS client authentication","TLS server authentication","Code signing","Email protection","Time stamping","OCSP signing","Any extended key usage"};
    private static final String[] EKU_OIDS={"2b06010505070302","2b06010505070301","2b06010505070303","2b06010505070304","2b06010505070308","2b06010505070309","551d2500"};
    static String[] usageValues(String key){return key.equals("ku")?KU_VALUES:EKU_VALUES;}
    static String[] usageLabels(String key){return key.equals("ku")?KU_LABELS:EKU_LABELS;}
    static String normalizeUsage(String key,String raw){
        if(raw.isEmpty()||raw.equals("default")||raw.equals("omit"))return raw;
        Set<String> selected=new LinkedHashSet<>(Arrays.asList(raw.split(",\\s*",-1)));
        List<String> allowed=Arrays.asList(usageValues(key));
        if(!allowed.containsAll(selected))throw new IllegalArgumentException("Unknown "+(key.equals("ku")?"key usage":"extended key usage")+".");
        if(key.equals("ku")&&(selected.contains("encipherOnly")||selected.contains("decipherOnly"))&&!selected.contains("keyAgreement"))
            throw new IllegalArgumentException("Encipher only and Decipher only require Key agreement.");
        List<String> ordered=new ArrayList<>();
        for(String value:allowed)if(selected.contains(value))ordered.add(value);
        return String.join(", ",ordered);
    }
    static List<String> selectedUsage(String key,String raw,boolean defaults){
        if(raw.equals("omit"))return List.of();
        if(raw.isEmpty()||raw.equals("default"))return defaults?List.of(usageValues(key)[0]):List.of();
        return Arrays.asList(raw.split(",\\s*"));
    }
    static String usageLabel(String key,String raw){
        List<String> selected=selectedUsage(key,raw,true);
        if(selected.isEmpty())return "Not included";
        List<String> labels=new ArrayList<>();
        for(int i=0;i<usageValues(key).length;i++)if(selected.contains(usageValues(key)[i]))labels.add(usageLabels(key)[i]);
        return String.join(", ",labels);
    }
    private static byte[] usageExtension(String key,List<String> selected){
        if(selected.isEmpty())return new byte[0];
        if(key.equals("ku")){
            int last=0;
            for(int i=0;i<KU_VALUES.length;i++)if(selected.contains(KU_VALUES[i]))last=i;
            byte[] bits=new byte[2+last/8];
            bits[0]=(byte)(7-last%8);
            for(int i=0;i<KU_VALUES.length;i++)if(selected.contains(KU_VALUES[i]))bits[1+i/8]|=(byte)(0x80 >>> (i%8));
            return Pki.der(0x30,Pki.join(Pki.hex("0603551d0f0101ff"),Pki.der(0x04,Pki.der(0x03,bits))));
        }
        byte[] oids=new byte[0];
        for(int i=0;i<EKU_VALUES.length;i++)if(selected.contains(EKU_VALUES[i]))oids=Pki.join(oids,Pki.der(0x06,Pki.hex(EKU_OIDS[i])));
        return Pki.der(0x30,Pki.join(Pki.hex("0603551d25"),Pki.der(0x04,Pki.der(0x30,oids))));
    }
    void validateSelfSignedUsage(){
        List<String> ku=selectedUsage("ku",get("ku"),true),eku=selectedUsage("eku",get("eku"),true);
        if(!ku.isEmpty()&&!ku.contains("digitalSignature"))throw new IllegalArgumentException("To install a self-signed client identity, include Digital signature or omit Key usage.");
        if(ku.contains("keyCertSign"))throw new IllegalArgumentException("Keybound creates end-entity certificates; Certificate signing requires a CA certificate.");
        if(!eku.isEmpty()&&!eku.contains("clientAuth")&&!eku.contains("anyExtendedKeyUsage"))throw new IllegalArgumentException("To install a self-signed client identity, include TLS client authentication, Any extended key usage, or omit Extended key usage.");
    }
    public static CsrSubject commonName(String cn){return new CsrSubject(Collections.singletonMap("cn",cn));}
    public String get(String key){return values.getOrDefault(key,"");}
    public String cn(){return get("cn");}
    public String defaultLabel(){return get("ou").isEmpty()?cn():cn()+" · "+get("ou");}
    public String preview(){
        String result=new X500Principal(subjectDer()).getName(X500Principal.RFC2253);
        if(!get("dns").isEmpty())result+="\nDNS SAN: "+get("dns");
        if(!get("email").isEmpty())result+="\nEmail SAN: "+get("email");
        if(!get("ku").isEmpty())result+="\nKey usage: "+usageLabel("ku",get("ku"));
        if(!get("eku").isEmpty())result+="\nExtended key usage: "+usageLabel("eku",get("eku"));
        return result;
    }
    private static void validateText(String label,String value,int limit){
        if(value.codePointCount(0,value.length())>limit||value.codePoints().anyMatch(c->Character.isISOControl(c)||(c>=0xd800&&c<=0xdfff)))
            throw new IllegalArgumentException(label+" must contain at most "+limit+" printable characters.");
    }
    private static List<String> names(String input,boolean email){
        LinkedHashSet<String> result=new LinkedHashSet<>();
        if(input.isEmpty())return new ArrayList<>();
        if(input.length()>8192)throw new IllegalArgumentException("Alternative-name list is too long.");
        for(String item:input.split("[,\\s]+")){
            if(item.isEmpty())continue;
            if(email){
                int at=item.indexOf('@');
                if(at<1||at!=item.lastIndexOf('@')||at>64)throw new IllegalArgumentException("Email SAN must be an address such as user@example.com.");
                String local=item.substring(0,at),domain=dnsName(item.substring(at+1));
                if(!local.matches("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+")||local.startsWith(".")||local.endsWith(".")||local.contains(".."))
                    throw new IllegalArgumentException("Email SAN requires an unquoted ASCII email address.");
                String address=local+"@"+domain;
                if(address.length()>254)throw new IllegalArgumentException("Email SAN is too long.");
                result.add(address);
            }else result.add(dnsName(item));
            if(result.size()>16)throw new IllegalArgumentException("Use at most 16 alternative names.");
        }
        return new ArrayList<>(result);
    }
    private static String dnsName(String input){
        String name=input.toLowerCase(Locale.ROOT);
        if(name.endsWith("."))name=name.substring(0,name.length()-1);
        if(name.isEmpty()||name.length()>253||name.matches("[0-9]+(\\.[0-9]+){3}"))throw new IllegalArgumentException("DNS SAN must be a hostname, not a URL or IP address.");
        for(String label:name.split("\\.",-1))
            if(label.length()>63||!label.matches("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?"))throw new IllegalArgumentException("Use ASCII DNS hostnames (punycode for international names), such as host.example.com.");
        return name;
    }
    byte[] subjectDer(){
        byte[] rdns=new byte[0];
        String[] keys={"c","st","l","o","ou","cn"};
        int[] arcs={6,8,7,10,11,3};
        for(int i=0;i<keys.length;i++){
            String value=get(keys[i]);if(value.isEmpty())continue;
            byte[] oid=Pki.der(0x06,new byte[]{0x55,0x04,(byte)arcs[i]});
            byte[] encoded=Pki.der(keys[i].equals("c")?0x13:0x0c,value.getBytes(StandardCharsets.UTF_8));
            rdns=Pki.join(rdns,Pki.der(0x31,Pki.der(0x30,Pki.join(oid,encoded))));
        }
        return Pki.der(0x30,rdns);
    }
    byte[] attributesDer(){return attributesDer(false);}
    byte[] attributesDer(boolean dedicatedClient){
        byte[] extensions=extensionsDer(dedicatedClient);
        if(extensions.length==2)return Pki.der(0xa0,new byte[0]);
        byte[] request=Pki.der(0x30,Pki.join(Pki.hex("06092a864886f70d01090e"),Pki.der(0x31,extensions)));
        return Pki.der(0xa0,request);
    }
    byte[] extensionsDer(boolean dedicatedClient){return extensionsDer(dedicatedClient,false);}
    byte[] extensionsDer(boolean dedicatedClient,boolean endEntity){
        byte[] names=new byte[0];
        for(String dns:names(get("dns"),false))names=Pki.join(names,Pki.der(0x82,dns.getBytes(StandardCharsets.US_ASCII)));
        for(String email:names(get("email"),true))names=Pki.join(names,Pki.der(0x81,email.getBytes(StandardCharsets.US_ASCII)));
        byte[] extensions=names.length==0?new byte[0]:Pki.der(0x30,Pki.join(
            Pki.hex("0603551d11"),Pki.der(0x04,Pki.der(0x30,names))));
        boolean defaults=dedicatedClient||endEntity;
        if(endEntity)validateSelfSignedUsage();
        extensions=Pki.join(extensions,usageExtension("ku",selectedUsage("ku",get("ku"),defaults)));
        extensions=Pki.join(extensions,usageExtension("eku",selectedUsage("eku",get("eku"),defaults)));
        if(endEntity)extensions=Pki.join(Pki.hex("300c0603551d130101ff04023000"),extensions);
        return Pki.der(0x30,extensions);
    }
}
