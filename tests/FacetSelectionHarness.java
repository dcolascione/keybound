package dev.keybound.app;

public final class FacetSelectionHarness {
    private static void check(boolean value,String message){
        if(!value)throw new AssertionError(message);
    }
    private static boolean matches(FacetSelection f,String... values){return f.matches(i->values[i]);}
    public static void main(String[] args){
        FacetSelection selection=new FacetSelection(2);
        check(matches(selection,"RSA","Signing"),"empty filters match anything");
        selection.set(0,"RSA",true);selection.set(0,"EC",true);
        check(matches(selection,"RSA","Signing"),"RSA included");
        check(matches(selection,"EC","Agreement"),"EC included");
        check(!matches(selection,"AES","Encryption"),"other algorithms excluded");
        check(selection.activeCount()==1 && selection.single(0)==null,"two choices are one active facet; no unique tint");
        selection.set(1,"Signing",true);
        check(matches(selection,"EC","Signing") && !matches(selection,"EC","Agreement"),"AND across facets");
        FacetSelection draft=selection.copy();draft.set(0,"RSA",false);
        check(matches(selection,"RSA","Signing"),"cancel leaves source unchanged");
        selection.replaceFrom(draft);
        check(!matches(selection,"RSA","Signing")&&"EC".equals(selection.single(0)),"apply draft");
        selection.set(0,"EC",false);
        check(matches(selection,"RSA","Signing"),"last unchecked restores Any within facet");
        selection.clear();
        check(selection.activeCount()==0&&matches(selection,"AES","Encryption"),"clear all");
        System.out.println("Passed facet filter union, intersection, draft, and reset tests.");
    }
}
