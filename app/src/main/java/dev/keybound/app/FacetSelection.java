package dev.keybound.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;

/** OR within a facet, AND across facets; an empty facet accepts every value. */
final class FacetSelection {
    private final List<Set<String>> facets=new ArrayList<>();

    FacetSelection(int count){
        for(int i=0;i<count;i++)facets.add(new LinkedHashSet<>());
    }
    int size(){return facets.size();}
    Set<String> values(int facet){return Collections.unmodifiableSet(facets.get(facet));}
    String single(int facet){
        Set<String> values=facets.get(facet);
        return values.size()==1?values.iterator().next():null;
    }
    int activeCount(){
        int n=0;for(Set<String> facet:facets)if(!facet.isEmpty())n++;
        return n;
    }
    void set(int facet,String value,boolean on){
        if(on)facets.get(facet).add(value);
        else facets.get(facet).remove(value);
    }
    boolean matches(IntFunction<String> value){
        for(int i=0;i<facets.size();i++){
            Set<String> selected=facets.get(i);
            if(!selected.isEmpty()&&!selected.contains(value.apply(i)))return false;
        }
        return true;
    }
    FacetSelection copy(){
        FacetSelection copy=new FacetSelection(size());
        copy.replaceFrom(this);return copy;
    }
    void replaceFrom(FacetSelection other){
        if(other==this)return;
        if(other.size()!=size())throw new IllegalArgumentException("Incompatible filter facets");
        for(int i=0;i<size();i++){
            Set<String> dest=facets.get(i);dest.clear();dest.addAll(other.facets.get(i));
        }
    }
    void clear(){for(Set<String> facet:facets)facet.clear();}
}
