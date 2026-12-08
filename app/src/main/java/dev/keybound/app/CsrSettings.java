package dev.keybound.app;

import android.content.SharedPreferences;
import java.util.*;

final class CsrSettings {
    static CsrSubject read(SharedPreferences prefs){
        Map<String,String> values=new LinkedHashMap<>();
        for(String key:CsrSubject.KEYS)values.put(key,prefs.getString(key.equals("cn")?"cn":"csr_"+key,""));
        return new CsrSubject(values);
    }
    static SharedPreferences.Editor edit(SharedPreferences prefs,CsrSubject subject){
        SharedPreferences.Editor editor=prefs.edit();
        for(String key:CsrSubject.KEYS)editor.putString(key.equals("cn")?"cn":"csr_"+key,subject.get(key));
        return editor;
    }
}
