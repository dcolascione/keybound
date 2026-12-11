package android.content;
import java.util.*;
public class SharedPreferences {
 private final Map<String,Object> values=new HashMap<>();
 public synchronized String getString(String k,String d){return (String)values.getOrDefault(k,d);}
 public synchronized boolean getBoolean(String k,boolean d){return (Boolean)values.getOrDefault(k,d);}
 public synchronized int getInt(String k,int d){return (Integer)values.getOrDefault(k,d);}
 @SuppressWarnings("unchecked") public synchronized Set<String> getStringSet(String k,Set<String> d){return new HashSet<>((Set<String>)values.getOrDefault(k,d));}
 public Editor edit(){return new Editor();}
 public class Editor {
  private final Map<String,Object> updates=new HashMap<>();
  public Editor putString(String k,String v){updates.put(k,v);return this;}
  public Editor putBoolean(String k,boolean v){updates.put(k,v);return this;}
  public Editor putInt(String k,int v){updates.put(k,v);return this;}
  public Editor putStringSet(String k,Set<String> v){updates.put(k,new HashSet<>(v));return this;}
  public void apply(){commit();}
  public boolean commit(){synchronized(SharedPreferences.this){updates.forEach((k,v)->{if(v==null)values.remove(k);else values.put(k,v);});}return true;}
 }
}
