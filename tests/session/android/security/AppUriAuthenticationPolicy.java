package android.security;
import android.net.Uri;import java.util.*;
public final class AppUriAuthenticationPolicy {
 private final Map<String,Map<Uri,String>> mappings;
 private AppUriAuthenticationPolicy(Map<String,Map<Uri,String>> mappings){this.mappings=new HashMap<>();mappings.forEach((k,v)->this.mappings.put(k,new HashMap<>(v)));}
 public Map<String,Map<Uri,String>> getAppAndUriMappings(){return mappings;}
 public static class Builder {
  private final Map<String,Map<Uri,String>> mappings=new HashMap<>();
  public Builder addAppAndUriMapping(String app,Uri uri,String alias){mappings.computeIfAbsent(app,k->new HashMap<>()).put(uri,alias);return this;}
  public AppUriAuthenticationPolicy build(){return new AppUriAuthenticationPolicy(mappings);}
 }
}
