package android.os;
import java.util.concurrent.ConcurrentLinkedQueue;
public class Handler {
 private static final ConcurrentLinkedQueue<Runnable> callbacks=new ConcurrentLinkedQueue<>();
 public Handler(Looper ignored){}
 public boolean post(Runnable callback){callbacks.add(callback);return true;}
 public static void drain(){for(Runnable next;(next=callbacks.poll())!=null;)next.run();}
}
