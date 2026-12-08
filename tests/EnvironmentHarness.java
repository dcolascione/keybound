package dev.keybound.app;
public final class EnvironmentHarness {
    static void check(String got,String expected){if(!got.equals(expected))throw new AssertionError(got+" != "+expected);}
    public static void main(String[] args){
        check(EnvironmentSuggestions.description("Office handset","Acme","Model Z"),"Office handset (Acme Model Z)");
        check(EnvironmentSuggestions.description(null,"Acme","Acme Model Z"),"Acme Model Z");
        check(EnvironmentSuggestions.description("Model Z","Acme","Model Z"),"Model Z");
        check(EnvironmentSuggestions.description(null,"unknown","unknown"),"");
        check(EnvironmentSuggestions.description("Desk\nphone",null,null),"Deskphone");
        String longName=EnvironmentSuggestions.description("😀".repeat(70),"Acme","Model Z");
        if(longName.codePointCount(0,longName.length())!=64)throw new AssertionError("OU limit");
        new CsrSubject(java.util.Map.of("cn","test-user","ou",longName));
        System.out.println("Passed 6 environment suggestion fallback, sanitization, deduplication and Unicode-bound checks");
    }
}
