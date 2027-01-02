package dev.keybound.app;

import android.app.AlertDialog;
import android.app.Activity;
import android.animation.ValueAnimator;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.TextView;

/** Original architectural ornament: brass tracery, pointed arches, leaded glass.
 * Decoration is drawn in the margins, never on top of text or interactive content. */
final class GothicDecor {
    private static final int GOLD=0xffe6bc77, SHADOW=0xff785130, HIGHLIGHT=0xffffdf9e;
    private static final int[] GLASS={0xffa33e46,0xff274f67,0xffb47b39,0xff42645d,0xff694776};
    private GothicDecor(){}
    private static final Motion MOTION=new Motion();
    static void resumeMotion(Activity activity){MOTION.start(activity);}
    static void pauseMotion(Activity activity){MOTION.stop(activity);}
    /** One foreground-only listener for all glass surfaces; no sensor permission or polling.
     * Use gravity rather than magnetic heading, since tilt is the intended parallax.
     * Android's animator-off setting disables both drift and tilt. */
    private static final class Motion implements SensorEventListener {
        final java.util.WeakHashMap<Drawable,Boolean> drawn=new java.util.WeakHashMap<>();
        Activity activity;
        SensorManager sensors;
        boolean active,reported;
        float x,y;
        void start(Activity owner){
            if(active&&owner==activity)return;
            if(activity!=null)stop(activity);
            activity=owner;active=true;reported=false;x=0;y=0;
            if(Build.VERSION.SDK_INT>=33&&ValueAnimator.areAnimatorsEnabled()){
                sensors=owner.getSystemService(SensorManager.class);
                if(sensors!=null){
                    Sensor sensor=sensors.getDefaultSensor(Sensor.TYPE_GRAVITY);
                    if(sensor==null)sensor=sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                    if(sensor!=null)sensors.registerListener(this,sensor,SensorManager.SENSOR_DELAY_UI);
                }
            }
            for(Drawable drawable:new java.util.ArrayList<>(drawn.keySet()))
                if(drawable!=null&&drawable.getCallback()!=null&&drawable.isVisible())drawable.invalidateSelf();
        }
        void stop(Activity owner){
            if(activity!=owner)return;
            if(sensors!=null)sensors.unregisterListener(this);
            sensors=null;activity=null;active=false;
        }
        @Override public void onSensorChanged(SensorEvent event){
            if(!active||activity==null||event.values.length<2)return;
            float gx=event.values[0]/SensorManager.GRAVITY_EARTH,gy=event.values[1]/SensorManager.GRAVITY_EARTH;
            if(!Float.isFinite(gx)||!Float.isFinite(gy))return;
            int rotation=activity.getDisplay()==null?Surface.ROTATION_0:activity.getDisplay().getRotation();
            float tx,ty;
            switch(rotation){
                case Surface.ROTATION_90:tx=gy;ty=gx;break;
                case Surface.ROTATION_180:tx=-gx;ty=gy;break;
                case Surface.ROTATION_270:tx=-gy;ty=-gx;break;
                default:tx=gx;ty=-gy;
            }
            // Low-pass acceleration and clamp extremes, preserving a small screen-space offset.
            x+=.15f*(Math.max(-1f,Math.min(1f,tx))-x);
            y+=.15f*(Math.max(-1f,Math.min(1f,ty))-y);
            if(!reported){reported=true;Log.i("KeyboundGlass","Orientation lighting sensor active");}
        }
        @Override public void onAccuracyChanged(Sensor sensor,int accuracy){}
    }
    static int dp(Context c,int n){return Math.round(c.getResources().getDisplayMetrics().density*n);}
    static Drawable frame(Context context,int fill,boolean bright){
        return new Frame(context,fill,bright,false);
    }
    static Drawable glassFrame(Context c){
        return new Frame(c,KeyboundPalette.PANEL,true,true);
    }
    static Drawable key(Context context,int fill,boolean bright){
        return new RippleDrawable(ColorStateList.valueOf(0x38e5cda0),frame(context,fill,bright),null);
    }
    // Hue is theatrical only. Algorithm, backing and security status remain textual.
    record Light(int hue,float strength){
        static final Light AMBIENT=new Light(0xffa45b72,.55f);
        static Light of(String algorithm,String backing){
            if(algorithm==null||algorithm.isBlank())return AMBIENT;
            String a=algorithm.toUpperCase(java.util.Locale.ROOT);
            int hue=a.contains("RSA")?0xffe2aa48:
                a.contains("ML-DSA")||a.contains("SLH-DSA")||a.contains("ML-KEM")||a.contains("FALCON")||a.contains("PQC")||a.contains("POST-QUANTUM")?0xffb692ed:
                a.equals("EC")||a.contains("ECD")||a.contains("ED25519")||a.contains("X25519")||a.equals("XDH")||a.contains("P-")?0xff4aafe5:
                a.contains("AES")||a.contains("HMAC")||a.contains("CHACHA")||a.contains("DESEDE")?0xff5fccac:AMBIENT.hue;
            float strength="StrongBox".equals(backing)?1f:"TEE".equals(backing)?.82f:.7f;
            return new Light(hue,strength);
        }
    }
    private static int mix(int a,int b,float f){
        f=Math.max(0,Math.min(1,f));
        return Color.rgb(Math.round(Color.red(a)*(1-f)+Color.red(b)*f),
            Math.round(Color.green(a)*(1-f)+Color.green(b)*f),
            Math.round(Color.blue(a)*(1-f)+Color.blue(b)*f));
    }
    /** Dark glass behind controls: a rose window, lancets and leadwork with coloured transmitted light. */
    private static void window(Canvas c,Paint p,float w,float h,Light light){
        if(w<10||h<10)return;
        final float pitch=Math.max(72,Math.min(150,w/3));
        final float cellH=pitch*1.9f;
        final int base=0xff18141b;
        p.setStyle(Paint.Style.FILL);p.setColor(base);c.drawRect(0,0,w,h,p);
        // Alternate diamonds and lancet-shaped panes. The lead lines stay dark.
        for(int j=0;j<=h/cellH;j++){
            float y=j*cellH;
            int count=(int)Math.ceil(w/pitch)+1;
            for(int i=0;i<count;i++){
                float x=i*pitch-((j&1)==0?0:pitch/2),mid=x+pitch/2;
                Path pane=new Path();pane.moveTo(x+2,y+cellH-2);pane.lineTo(x+2,y+cellH*.43f);
                pane.quadTo(x+2,y+cellH*.2f,mid,y+2);pane.quadTo(x+pitch-2,y+cellH*.2f,x+pitch-2,y+cellH*.43f);
                pane.lineTo(x+pitch-2,y+cellH-2);pane.close();
                int paneColor=mix(GLASS[(i+j*2)%GLASS.length],light.hue,.66f);
                p.setShader(new RadialGradient(mid,y+cellH*.42f,cellH*.58f,
                    mix(base,paneColor,.46f*light.strength),mix(base,paneColor,.15f*light.strength),Shader.TileMode.CLAMP));
                c.drawPath(pane,p);p.setShader(null);
                p.setColor(0xff100f13);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2.5f);c.drawPath(pane,p);
                c.drawLine(mid,y+4,mid,y+cellH-2,p);
                c.drawLine(x+3,y+cellH*.62f,x+pitch-3,y+cellH*.62f,p);
                p.setStrokeWidth(.9f);p.setColor(mix(base,light.hue,.38f*light.strength));c.drawPath(pane,p);
                p.setStyle(Paint.Style.FILL);
                p.setColor(mix(base,light.hue,.26f*light.strength));diamond(c,p,mid,y+cellH*.43f,pitch*.12f);
            }
        }
        // Large rose medallion: kept dark enough to remain a decorative background.
        float x=w/2,y=Math.min(h*.29f,w*.48f),r=Math.min(w*.43f,h*.27f);
        if(r>10){
            p.setShader(new RadialGradient(x,y,r*1.6f,mix(base,light.hue,.32f*light.strength),0x0018141b,Shader.TileMode.CLAMP));
            c.drawCircle(x,y,r*1.6f,p);p.setShader(null);
            p.setColor(base);c.drawCircle(x,y,r,p);
            for(int i=0;i<12;i++){
                c.save();c.rotate(i*30,x,y);
                Path petal=new Path();petal.moveTo(x,y-r*.94f);petal.quadTo(x+r*.27f,y-r*.55f,x,y-r*.2f);
                petal.quadTo(x-r*.27f,y-r*.55f,x,y-r*.94f);petal.close();
                int color=mix(GLASS[i%GLASS.length],light.hue,.75f);
                p.setStyle(Paint.Style.FILL);p.setShader(new LinearGradient(x,y-r,x,y,mix(base,color,.50f*light.strength),mix(base,color,.12f),Shader.TileMode.CLAMP));
                c.drawPath(petal,p);p.setShader(null);
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.4f);p.setColor(mix(base,light.hue,.35f*light.strength));c.drawPath(petal,p);c.restore();
            }
            p.setStyle(Paint.Style.STROKE);p.setColor(mix(base,light.hue,.45f*light.strength));p.setStrokeWidth(2);c.drawCircle(x,y,r,p);c.drawCircle(x,y,r*.91f,p);
            p.setStyle(Paint.Style.FILL);p.setColor(mix(base,light.hue,.38f*light.strength));diamond(c,p,x,y,r*.14f);
        }
        p.setShader(null);p.setStyle(Paint.Style.FILL);
    }
    /** Android's accelerated Canvas evaluates AGSL as a fragment shader, without
     * adding a separate GL surface (which would complicate scrolling and IME).
     * The artwork is cached; only lighting uniforms change per frame. */
    @android.annotation.TargetApi(33)
    private static final class GlassShader {
        private static final String SOURCE = """
            uniform shader glass;
            uniform float2 size;
            uniform float3 tint;
            uniform float strength;
            uniform float phase;
            uniform float2 tilt;

            half4 main(float2 p) {
                float2 uv = p / size;
                // Smoothly varying surface normals of imperfect, hand-blown glass.
                float2 n = float2(
                    sin(p.x * .055 + sin(p.y * .027) * 1.4)
                        + .42 * sin(p.x * .22 + p.y * .09),
                    cos(p.y * .041 + sin(p.x * .031) * 1.2)
                        + .42 * cos(p.y * .19 - p.x * .12));
                n *= .66;
                float2 lightUV = float2(.49 + .055 * sin(phase - .8),
                                         .30 + .035 * cos(phase)) + tilt * float2(.12, .085);
                float2 delta = (uv - lightUV) * float2(size.x / size.y, 1.0);
                float dist = length(delta);
                // Small displacement of the cached leaded-glass artwork.
                float2 bend = n * (1.6 + 1.2 * strength);
                half3 pane = glass.eval(p + bend).rgb;
                half3 original = glass.eval(p).rgb;
                // The dark leadwork remains legible; refraction is strongest in panes.
                float transmissive = smoothstep(.095, .24, float(max(original.r, max(original.g, original.b))));
                float falloff = exp(-dist * dist * 15.0);
                float3 normal = normalize(float3(n * .33, 1.0));
                float3 ray = normalize(float3(-delta * 2.8, .42));
                float facing = max(0.0, dot(normal, ray));
                float highlight = pow(facing, 18.0) * falloff;
                // Curved caustic streaks and broad, tinted spill from the window.
                float ripple = sin(p.x * .061 + p.y * .021 + n.y * 1.45 + .46 * sin(phase) + tilt.x * .65);
                float caustic = pow(max(0.0, ripple), 8.0) * falloff;
                float shafts = pow(max(0.0, cos((uv.x - lightUV.x) * 17.0 + uv.y * 2.7)), 12.0);
                float ambient = .024 + .036 * strength;
                float3 color = mix(float3(original), float3(pane), transmissive * .85);
                color *= .92 + strength * (.66 * falloff + .22 * facing);
                color += tint * (ambient + strength * (.09 * falloff + .055 * shafts * falloff));
                // Concentrate the extra luminosity inside the glass, not on the lead.
                color += tint * transmissive * strength * (.145 * falloff + .28 * highlight + .11 * caustic);
                color += float3(1.0, .89, .72) * transmissive * highlight * strength * .055;
                // Edge vignette leaves text controls unobscured.
                float vignette = clamp(1.08 - .28 * length((uv - .5) * 1.8), .70, 1.0);
                return half4(half3(clamp(color * vignette, 0.0, .63)), 1.0);
            }
            """;
        private final RuntimeShader shader=new RuntimeShader(SOURCE);
        private Bitmap texture;
        private BitmapShader input;
        private final Paint texturePaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean reported,tiltReported;
        void draw(Canvas c,Paint p,float w,float h,Light light,float phase,float tiltX,float tiltY) {
            int width=Math.max(1,(int)Math.ceil(w)),height=Math.max(1,(int)Math.ceil(h));
            if(texture==null||texture.getWidth()!=width||texture.getHeight()!=height){
                // At most one dp-resolution cache per drawable; no explicit recycle
                // while an asynchronous RenderThread may still reference the image.
                texture=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
                window(new Canvas(texture),texturePaint,width,height,new Light(0xff9f8c86,1f));
                input=new BitmapShader(texture,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
                input.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
                shader.setInputShader("glass",input);
            }
            shader.setFloatUniform("size",w,h);
            shader.setFloatUniform("tint",Color.red(light.hue)/255f,Color.green(light.hue)/255f,Color.blue(light.hue)/255f);
            shader.setFloatUniform("strength",light.strength);
            shader.setFloatUniform("phase",phase);
            shader.setFloatUniform("tilt",tiltX,tiltY);
            p.setStyle(Paint.Style.FILL);p.setColor(Color.WHITE);p.setShader(shader);
            try{c.drawRect(0,0,w,h,p);}finally{p.setShader(null);}
            if(!reported){reported=true;Log.i("KeyboundGlass","AGSL lighting rendered on accelerated Canvas");}
            if(!tiltReported&&(Math.abs(tiltX)>.04f||Math.abs(tiltY)>.04f)){
                tiltReported=true;Log.i("KeyboundGlass","AGSL orientation lighting applied");
            }
        }
    }
    /** Hardware-composited transmitted light on immutable jewel artwork. Keep
     * the full AGSL refraction on the architectural backdrop; extra RuntimeShader
     * surfaces for small decorative bands can stress emulator render drivers.
     * A moving spotlight uses the same phase, orientation and algorithm hue. */
    private static final class RoseLighting {
        private final Paint artPaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        private Bitmap art;
        private boolean reported,tiltReported;
        void draw(Canvas c,Paint p,float w,float h,Light light,float phase,float tiltX,float tiltY){
            int width=Math.max(1,(int)Math.ceil(w)),height=Math.max(1,(int)Math.ceil(h));
            if(art==null||art.getWidth()!=width||art.getHeight()!=height){
                art=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
                friezeArt(new Canvas(art),new Paint(Paint.ANTI_ALIAS_FLAG),width,height,new Light(0xff9f8c86,1f));
            }
            c.drawBitmap(art,null,new RectF(0,0,w,h),artPaint);
            float r=Math.min(h/2-2,w/4),cx=w/2+r*(.26f*(float)Math.sin(phase)+.54f*tiltX),
                cy=h/2+r*(.16f*(float)Math.cos(phase)+.42f*tiltY);
            int tint=light.hue&0xffffff;
            p.setStyle(Paint.Style.FILL);p.setColor(Color.WHITE);
            // Soft coloured light spans the rose and the adjacent lancets.
            p.setShader(new RadialGradient(cx,cy,r*2.0f,
                new int[]{0x74000000|tint,0x30000000|tint,tint},
                new float[]{0,.43f,1},Shader.TileMode.CLAMP));
            p.setBlendMode(BlendMode.SCREEN);c.drawRect(0,0,w,h,p);
            // A second small warm highlight glides within the central window.
            p.setShader(new RadialGradient(cx,cy,r*.72f,0x66fff1bc,0x00fff1bc,Shader.TileMode.CLAMP));
            c.save();Path rose=new Path();rose.addCircle(w/2,h/2,r,Path.Direction.CW);c.clipPath(rose);
            c.drawRect(0,0,w,h,p);c.restore();
            p.setShader(null);p.setBlendMode(null);
            if(c.isHardwareAccelerated()&&!reported){reported=true;Log.i("KeyboundGlass","Canvas luminous rose rendered");}
            if(c.isHardwareAccelerated()&&!tiltReported&&(Math.abs(tiltX)>.04f||Math.abs(tiltY)>.04f)){
                tiltReported=true;Log.i("KeyboundGlass","Canvas rose orientation applied");
            }
        }
    }
    private static final class Lighting {
        private static final long DURATION_MS=2600, FRAME_MS=83, IDLE_PERIOD_MS=28000;
        private Light from=Light.AMBIENT, target=Light.AMBIENT;
        private long changed=0;
        private GlassShader effect;
        private RoseLighting rose;
        private boolean failed;
        private final Runnable frame;
        private final boolean decorative;
        Lighting(Drawable owner){this(owner,false);}
        Lighting(Drawable owner,boolean decorative){frame=owner::invalidateSelf;this.decorative=decorative;}
        private float progress(long now){return Math.min(1f,Math.max(0f,(now-changed)/(float)DURATION_MS));}
        private Light current(float t){
            float eased=t*t*(3-2*t);
            return new Light(mix(from.hue,target.hue,eased),from.strength+(target.strength-from.strength)*eased);
        }
        void illuminate(Drawable owner,Light value){
            if(!target.equals(value)){
                from=current(progress(SystemClock.uptimeMillis()));target=value;changed=SystemClock.uptimeMillis();
                owner.invalidateSelf();
            }
        }
        void draw(Drawable owner,Canvas c,Paint p,float w,float h){
            if(w<10||h<10)return;
            long now=SystemClock.uptimeMillis();
            if(changed==0)changed=now;
            boolean motion=MOTION.active&&ValueAnimator.areAnimatorsEnabled();
            float t=motion?progress(now):1f;
            Light light=current(t);
            float phase=motion?(float)(2*Math.PI*(now%IDLE_PERIOD_MS)/(double)IDLE_PERIOD_MS):0f;
            if(decorative){
                if(rose==null)rose=new RoseLighting();
                rose.draw(c,p,w,h,light,phase,motion?MOTION.x:0f,motion?MOTION.y:0f);
                MOTION.drawn.put(owner,Boolean.TRUE);
                owner.unscheduleSelf(frame);
                if(motion&&owner.isVisible()&&owner.getCallback()!=null)owner.scheduleSelf(frame,now+FRAME_MS);
                return;
            }
            if(Build.VERSION.SDK_INT>=33&&c.isHardwareAccelerated()&&!failed){
                try{
                    if(effect==null)effect=new GlassShader();
                    effect.draw(c,p,w,h,light,phase,motion?MOTION.x:0f,motion?MOTION.y:0f);
                    MOTION.drawn.put(owner,Boolean.TRUE);
                    owner.unscheduleSelf(frame);
                    if(motion&&owner.isVisible()&&owner.getCallback()!=null)owner.scheduleSelf(frame,now+FRAME_MS);
                    return;
                }catch(RuntimeException e){
                    // Older or incompatible rendering paths keep the existing static glass.
                    failed=true;Log.w("KeyboundGlass","AGSL unavailable; using Canvas glass",e);
                }
            }
            window(c,p,w,h,target);
        }
        Light target(){return target;}
    }
    /** Smoked, dark glass behind copy, with a bright uninterrupted strip of glass
     * at each margin. The quiet central field is independent of shader phase/tilt.
     * This is painted after refraction, so moving caustics cannot wash out text. */
    private static void readingVeil(Canvas c,Paint p,float w,float h,float border){
        if(w<=0||h<=0)return;
        float margin=Math.min(border,w*.045f), fade=Math.min(14,w*.055f);
        float a=margin/w,b=(margin+fade)/w;
        int matte=0xdf1c141a; // even at max shader output, quiet field is dark.
        p.setStyle(Paint.Style.FILL);p.setColor(Color.WHITE);
        p.setShader(new LinearGradient(0,0,w,0,
            new int[]{0x001c141a,0x001c141a,matte,matte,0x001c141a,0x001c141a},
            new float[]{0,a,b,1-b,1-a,1},Shader.TileMode.CLAMP));
        c.drawRect(0,0,w,h,p);p.setShader(null);
    }
    static final class Backdrop extends Drawable {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float unit;
        private final boolean quiet;
        private final Lighting lighting=new Lighting(this);
        Backdrop(Context c){this(c,true);}
        Backdrop(Context c,boolean quiet){unit=c.getResources().getDisplayMetrics().density;this.quiet=quiet;}
        void illuminate(Light value){lighting.illuminate(this,value);}
        @Override public void draw(Canvas canvas){Rect b=getBounds();canvas.save();canvas.translate(b.left,b.top);canvas.scale(unit,unit);
            float w=b.width()/unit,h=b.height()/unit;
            lighting.draw(this,canvas,paint,w,h);
            if(quiet)readingVeil(canvas,paint,w,h,5);
            canvas.restore();}
        @Override public void setAlpha(int alpha){paint.setAlpha(alpha);}
        @Override public void setColorFilter(ColorFilter f){paint.setColorFilter(f);}
        @Override public int getOpacity(){return PixelFormat.OPAQUE;}
    }
    static void illuminate(AlertDialog dialog,Light light){
        if(dialog==null||dialog.getWindow()==null)return;
        Drawable bg=dialog.getWindow().getDecorView().getBackground();
        if(bg instanceof InsetDrawable)bg=((InsetDrawable)bg).getDrawable();
        if(bg instanceof Frame)((Frame)bg).illuminate(light);
        illuminateFriezes(dialog.getWindow().getDecorView(),light);
    }
    static Drawable card(Context c,int fill,boolean bright){
        return frame(c,(fill&0xffffff)|0xfa000000,bright);
    }
    private static final class Frame extends Drawable {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float u;
        private final int fill;
        private final boolean bright,glassBorder;
        private final Lighting lighting=new Lighting(this);
        void illuminate(Light value){lighting.illuminate(this,value);}
        Frame(Context c,int fill,boolean bright,boolean glassBorder){u=c.getResources().getDisplayMetrics().density;this.fill=fill;this.bright=bright;this.glassBorder=glassBorder;}
        @Override public void draw(Canvas c){
            Rect b=getBounds();float w=b.width()/u,h=b.height()/u;
            if(w<=0||h<=0)return;
            c.save();c.translate(b.left,b.top);c.scale(u,u);
            p.setStyle(Paint.Style.FILL);p.setColor(fill);c.drawRect(0,0,w,h,p);
            if(glassBorder){
                lighting.draw(this,c,p,w,h);
                readingVeil(c,p,w,h,5);
            }
            // Beveled brass against an ink-dark substrate, not a flat Material edge.
            if(w>20&&h>20){
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2);
                p.setColor(0xff100c11);c.drawRect(2,2,w-2,h-2,p);
            }
            Light light=lighting.target();
            if(w>12&&h>12){
                if(glassBorder){
                    p.setStyle(Paint.Style.FILL);
                    for(int i=0;i<(int)Math.ceil(w/14);i++){
                        p.setColor(mix(GLASS[i%GLASS.length],light.hue,.36f*light.strength));
                        float l=i*14+1,r=Math.min(l+12,w-1);
                        if(r>l){c.drawRect(l,1,r,5,p);c.drawRect(l,h-5,r,h-1,p);}
                    }
                    for(int i=0;i<(int)Math.ceil(h/14);i++){
                        p.setColor(mix(GLASS[(i+2)%GLASS.length],light.hue,.36f*light.strength));
                        float t=i*14+1,bottom=Math.min(t+12,h-1);
                        if(bottom>t){c.drawRect(1,t,5,bottom,p);c.drawRect(w-5,t,w-1,bottom,p);}
                    }
                }
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1);p.setColor(bright?GOLD:SHADOW);
                c.drawRect(.5f,.5f,w-.5f,h-.5f,p);
                p.setColor(bright?HIGHLIGHT:0xff5e4432);
                float inner=glassBorder?6:3;
                if(w>inner*2&&h>inner*2)c.drawRect(inner,inner,w-inner,h-inner,p);
                float span=Math.min(glassBorder?18:13,Math.min(w,h)/3);
                for(int sx:new int[]{-1,1})for(int sy:new int[]{-1,1}){
                    c.save();c.translate(sx==1?0:w,sy==1?0:h);c.scale(sx,sy);
                    p.setStyle(Paint.Style.FILL);p.setColor(bright?mix(GLASS[(sx+sy+4)%GLASS.length],0xff7e4a28,.35f):0xff604046);
                    Path glass=new Path();glass.moveTo(1,1);glass.lineTo(span,1);glass.quadTo(5,5,1,span);glass.close();
                    c.drawPath(glass,p);
                    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1);p.setColor(bright?GOLD:SHADOW);
                    c.drawPath(glass,p);
                    Path curl=new Path();curl.moveTo(3,span);curl.quadTo(9,span*.6f,span,3);c.drawPath(curl,p);
                    // A stylized three-leaf finial engraved into each corner.
                    if(span>=10){
                        p.setColor(HIGHLIGHT);p.setStrokeWidth(.7f);
                        Path fleur=new Path();fleur.moveTo(3,3);fleur.quadTo(7,2,7,6);
                        fleur.quadTo(10,5,span-1,3);
                        fleur.moveTo(3,3);fleur.quadTo(2,7,6,7);
                        fleur.quadTo(5,10,3,span-1);
                        c.drawPath(fleur,p);
                        p.setStyle(Paint.Style.FILL);diamond(c,p,4,4,1.6f);
                    }
                    c.restore();
                }
                p.setStyle(Paint.Style.FILL);p.setColor(bright?GOLD:SHADOW);
                diamond(c,p,w/2,3,2.7f);diamond(c,p,w/2,h-3,2.7f);
                if(bright&&w>90){
                    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(.7f);p.setColor(GOLD);
                    for(float yy:new float[]{4,h-4}) {
                        c.drawLine(w/2-15,yy,w/2-5,yy,p);
                        c.drawLine(w/2+5,yy,w/2+15,yy,p);
                    }
                    p.setStyle(Paint.Style.FILL);diamond(c,p,w/2-18,4,1.3f);diamond(c,p,w/2+18,4,1.3f);
                }
            }
            c.restore();
        }
        @Override public void setAlpha(int a){p.setAlpha(a);}
        @Override public void setColorFilter(ColorFilter f){p.setColorFilter(f);}
        @Override public int getOpacity(){return (fill>>>24)==255?PixelFormat.OPAQUE:PixelFormat.TRANSLUCENT;}
    }
    private static void diamond(Canvas c,Paint p,float x,float y,float r){
        Path d=new Path();d.moveTo(x,y-r);d.lineTo(x+r,y);d.lineTo(x,y+r);d.lineTo(x-r,y);d.close();c.drawPath(d,p);
    }
    /** A dedicated, un-veiled rose window: luminous jewel panes in an ornate
     * stone-like frame. The narrow divider uses the same tracery without motion. */
    private static void friezeArt(Canvas c,Paint p,float w,float h,Light light){
        if(w<12||h<4)return;
        p.setShader(null);p.setStyle(Paint.Style.FILL);p.setColor(0xff190f18);c.drawRect(0,0,w,h,p);
        float pitch=Math.max(12,h*.55f);
        int count=Math.max(1,(int)(w/pitch));float cell=w/count;
        for(int i=0;i<count;i++){
            float x=i*cell,mid=x+cell/2;
            Path arch=new Path();arch.moveTo(x+1,h-3);arch.lineTo(x+1,h*.53f);
            arch.quadTo(x+1,h*.28f,mid,3);arch.quadTo(x+cell-1,h*.28f,x+cell-1,h*.53f);
            arch.lineTo(x+cell-1,h-3);arch.close();
            p.setStyle(Paint.Style.FILL);int pane=mix(GLASS[i%GLASS.length],light.hue,.16f);
            p.setShader(new LinearGradient(mid,2,mid,h,
                mix(pane,0xffffe4a0,.42f),mix(pane,0xff1d1016,.10f),Shader.TileMode.CLAMP));
            c.drawPath(arch,p);p.setShader(null);
            p.setColor(0xff20131a);p.setStrokeWidth(1.5f);p.setStyle(Paint.Style.STROKE);c.drawPath(arch,p);
            c.drawLine(mid,4,mid,h-3,p);
            p.setColor(GOLD);p.setStrokeWidth(.75f);c.drawPath(arch,p);
            if(h>=20){
                p.setStyle(Paint.Style.FILL);p.setColor(HIGHLIGHT);
                diamond(c,p,mid,h*.49f,Math.min(2.2f,cell*.12f));
            }
        }
        if(h>=24){
            float r=Math.min(h/2-2,w/4),x=w/2,y=h/2;
            p.setStyle(Paint.Style.FILL);
            p.setShader(new RadialGradient(x,y,r*1.35f,0xffe3aa72,0x00190f18,Shader.TileMode.CLAMP));
            c.drawCircle(x,y,r*1.35f,p);p.setShader(null);
            p.setColor(0xff1d1018);c.drawCircle(x,y,r+1.4f,p);
            p.setColor(HIGHLIGHT);c.drawCircle(x,y,r,p);
            p.setColor(0xff28121c);c.drawCircle(x,y,r-1.4f,p);
            // Twelve broad petal-shaped panes and a ring of small jewel panes.
            for(int i=0;i<12;i++){
                c.save();c.rotate(i*30,x,y);
                int glass=mix(GLASS[(i+1)%GLASS.length],light.hue,.14f);
                Path petal=new Path();petal.moveTo(x,y-r*.87f);
                petal.quadTo(x+r*.22f,y-r*.66f,x+r*.115f,y-r*.45f);
                petal.quadTo(x+r*.08f,y-r*.32f,x,y-r*.24f);
                petal.quadTo(x-r*.08f,y-r*.32f,x-r*.115f,y-r*.45f);
                petal.quadTo(x-r*.22f,y-r*.66f,x,y-r*.87f);petal.close();
                p.setStyle(Paint.Style.FILL);
                p.setShader(new RadialGradient(x,y-r*.56f,r*.40f,
                    mix(glass,0xffffefbc,.57f),mix(glass,0xff351425,.08f),Shader.TileMode.CLAMP));
                c.drawPath(petal,p);p.setShader(null);
                p.setStyle(Paint.Style.STROKE);p.setColor(0xff27151c);p.setStrokeWidth(1f);c.drawPath(petal,p);
                p.setColor(GOLD);p.setStrokeWidth(.55f);c.drawPath(petal,p);
                p.setStyle(Paint.Style.FILL);p.setColor(mix(glass,0xffffefbc,.40f));
                diamond(c,p,x,y-r*.91f,Math.max(.9f,r*.065f));
                c.restore();
            }
            p.setStyle(Paint.Style.STROKE);p.setColor(HIGHLIGHT);p.setStrokeWidth(.65f);
            c.drawCircle(x,y,r*.93f,p);c.drawCircle(x,y,r*.24f,p);
            p.setStyle(Paint.Style.FILL);p.setColor(0xff40212a);c.drawCircle(x,y,r*.22f,p);
            p.setShader(new RadialGradient(x,y,r*.20f,0xfffff5c9,0xffe78239,Shader.TileMode.CLAMP));
            c.drawCircle(x,y,r*.17f,p);p.setShader(null);
        }
        p.setStyle(Paint.Style.STROKE);p.setColor(HIGHLIGHT);p.setStrokeWidth(1);
        c.drawLine(0,.5f,w,.5f,p);c.drawLine(0,h-.5f,w,h-.5f,p);
        p.setStyle(Paint.Style.FILL);
    }
    private static final class Frieze extends Drawable {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float u;
        private final Lighting lighting=new Lighting(this,true);
        Frieze(Context c){u=c.getResources().getDisplayMetrics().density;}
        void illuminate(Light light){lighting.illuminate(this,light);}
        @Override public void draw(Canvas c){
            Rect b=getBounds();float w=b.width()/u,h=b.height()/u;
            if(w<=0||h<=0)return;
            c.save();c.translate(b.left,b.top);c.scale(u,u);
            if(h>=24)lighting.draw(this,c,paint,w,h);
            else friezeArt(c,paint,w,h,lighting.target());
            c.restore();
        }
        @Override public void setAlpha(int a){paint.setAlpha(a);}
        @Override public void setColorFilter(ColorFilter f){paint.setColorFilter(f);}
        @Override public int getOpacity(){return PixelFormat.OPAQUE;}
    }
    static View frieze(Context context){
        View v=new View(context);
        v.setBackground(new Frieze(context));
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);return v;
    }
    static void illuminateFriezes(View view,Light light){
        if(view.getBackground() instanceof Frieze f)f.illuminate(light);
        if(view instanceof android.view.ViewGroup group)
            for(int i=0;i<group.getChildCount();i++)illuminateFriezes(group.getChildAt(i),light);
    }
    static void book(TextView view){
        Typeface previous=view.getTypeface();
        view.setTypeface(Typeface.SERIF,previous==null?Typeface.NORMAL:previous.getStyle());
    }
    static void code(TextView view){
        view.setTypeface(view.getResources().getFont(R.font.libertinus_mono));
        // Libertinus provides a deliberately distinguishable zero for identifiers.
        view.setFontFeatureSettings("'zero' 1");
    }
    static final class BookAdapter extends ArrayAdapter<String> {
        BookAdapter(Context c,int layout){super(c,layout);}
        BookAdapter(Context c,int layout,java.util.List<String> values){super(c,layout,values);}
        BookAdapter(Context c,int layout,String[] values){super(c,layout,values);}
        private View font(View row){
            if(row instanceof TextView text)book(text);
            return row;
        }
        @Override public View getView(int position,View convertView,ViewGroup parent){
            return font(super.getView(position,convertView,parent));
        }
        @Override public View getDropDownView(int position,View convertView,ViewGroup parent){
            return font(super.getDropDownView(position,convertView,parent));
        }
    }
    static void heading(TextView view){
        view.setTypeface(Typeface.SERIF,Typeface.BOLD);
        view.setTextColor(KeyboundPalette.BRASS);
        view.setShadowLayer(dp(view.getContext(),1),0,dp(view.getContext(),1),0xff10090d);
    }
    /** Blackletter-inspired display face, restricted to titles; body copy uses the
     * book serif, so aliases, error details and form values stay unambiguous. */
    static void displayHeading(TextView view){
        heading(view);
        try{
            view.setTypeface(Typeface.create(view.getResources().getFont(R.font.grenze_gotisch),650,false));
        }catch(RuntimeException ignored){}
        view.setLetterSpacing(.025f);
    }
    static void dress(AlertDialog dialog){
        if(dialog.getWindow()==null)return;
        Context context=dialog.getContext();
        // Keep the system's dialog mechanics, including list scrolling, buttons and IME.
        dialog.getWindow().setBackgroundDrawable(new InsetDrawable(glassFrame(context),dp(context,6)));
        dialog.getWindow().getDecorView().setPadding(dp(context,8),dp(context,8),dp(context,8),dp(context,8));
        int titleId=context.getResources().getIdentifier("alertTitle","id","android");
        View title=titleId==0?null:dialog.findViewById(titleId);
        if(title instanceof TextView){
            TextView text=(TextView)title;displayHeading(text);text.setTextSize(25);
        }
        TextView message=dialog.findViewById(android.R.id.message);
        if(message!=null)book(message);
        for(int which:new int[]{AlertDialog.BUTTON_POSITIVE,AlertDialog.BUTTON_NEGATIVE,AlertDialog.BUTTON_NEUTRAL}){
            Button button=dialog.getButton(which);
            if(button!=null){
                button.setAllCaps(false);
                button.setTypeface(Typeface.SERIF,Typeface.BOLD);
                button.setBackground(new InsetDrawable(key(context,KeyboundPalette.OXBLOOD,true),dp(context,2)));
                button.setPadding(dp(context,10),button.getPaddingTop(),dp(context,10),button.getPaddingBottom());
                button.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{0xffc5aca4,KeyboundPalette.BRASS}));
            }
        }
    }
    static final class Builder extends AlertDialog.Builder {
        Builder(Context context){super(context);}
        @Override public AlertDialog show(){AlertDialog result=super.show();dress(result);return result;}
    }
}
