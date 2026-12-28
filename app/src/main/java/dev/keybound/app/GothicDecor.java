package dev.keybound.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

/** Original architectural ornament: brass tracery, pointed arches, leaded glass.
 * Decoration is drawn in the margins, never on top of text or interactive content. */
final class GothicDecor {
    private static final int GOLD=0xffbc9760, SHADOW=0xff70533c;
    private static final int[] GLASS={0xffa33e46,0xff274f67,0xffb47b39,0xff42645d,0xff694776};
    private GothicDecor(){}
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
                    mix(base,paneColor,.40f*light.strength),mix(base,paneColor,.13f*light.strength),Shader.TileMode.CLAMP));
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
                p.setStyle(Paint.Style.FILL);p.setShader(new LinearGradient(x,y-r,x,y,mix(base,color,.43f*light.strength),mix(base,color,.12f),Shader.TileMode.CLAMP));
                c.drawPath(petal,p);p.setShader(null);
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.4f);p.setColor(mix(base,light.hue,.35f*light.strength));c.drawPath(petal,p);c.restore();
            }
            p.setStyle(Paint.Style.STROKE);p.setColor(mix(base,light.hue,.45f*light.strength));p.setStrokeWidth(2);c.drawCircle(x,y,r,p);c.drawCircle(x,y,r*.91f,p);
            p.setStyle(Paint.Style.FILL);p.setColor(mix(base,light.hue,.38f*light.strength));diamond(c,p,x,y,r*.14f);
        }
        p.setShader(null);p.setStyle(Paint.Style.FILL);
    }
    static final class Backdrop extends Drawable {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float unit;
        private Light light=Light.AMBIENT;
        Backdrop(Context c){unit=c.getResources().getDisplayMetrics().density;}
        void illuminate(Light value){if(!light.equals(value)){light=value;invalidateSelf();}}
        @Override public void draw(Canvas canvas){Rect b=getBounds();canvas.save();canvas.translate(b.left,b.top);canvas.scale(unit,unit);
            window(canvas,paint,b.width()/unit,b.height()/unit,light);canvas.restore();}
        @Override public void setAlpha(int alpha){paint.setAlpha(alpha);}
        @Override public void setColorFilter(ColorFilter f){paint.setColorFilter(f);}
        @Override public int getOpacity(){return PixelFormat.OPAQUE;}
    }
    static void illuminate(AlertDialog dialog,Light light){
        if(dialog==null||dialog.getWindow()==null)return;
        Drawable bg=dialog.getWindow().getDecorView().getBackground();
        if(bg instanceof InsetDrawable)bg=((InsetDrawable)bg).getDrawable();
        if(bg instanceof Frame)((Frame)bg).illuminate(light);
    }
    static Drawable card(Context c,int fill,boolean bright){
        return frame(c,(fill&0xffffff)|0xd9000000,bright);
    }
    private static final class Frame extends Drawable {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float u;
        private final int fill;
        private final boolean bright,glassBorder;
        private Light light=Light.AMBIENT;
        void illuminate(Light value){if(!light.equals(value)){light=value;invalidateSelf();}}
        Frame(Context c,int fill,boolean bright,boolean glassBorder){u=c.getResources().getDisplayMetrics().density;this.fill=fill;this.bright=bright;this.glassBorder=glassBorder;}
        @Override public void draw(Canvas c){
            Rect b=getBounds();float w=b.width()/u,h=b.height()/u;
            if(w<=0||h<=0)return;
            c.save();c.translate(b.left,b.top);c.scale(u,u);
            p.setStyle(Paint.Style.FILL);p.setColor(fill);c.drawRect(0,0,w,h,p);
            if(glassBorder)window(c,p,w,h,light);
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
                p.setColor(bright?SHADOW:0xff483731);
                float inner=glassBorder?6:3;
                if(w>inner*2&&h>inner*2)c.drawRect(inner,inner,w-inner,h-inner,p);
                float span=Math.min(14,Math.min(w,h)/3);
                for(int sx:new int[]{-1,1})for(int sy:new int[]{-1,1}){
                    c.save();c.translate(sx==1?0:w,sy==1?0:h);c.scale(sx,sy);
                    p.setStyle(Paint.Style.FILL);p.setColor(bright?GLASS[(sx+sy+4)%GLASS.length]:0xff604046);
                    Path glass=new Path();glass.moveTo(1,1);glass.lineTo(span,1);glass.quadTo(5,5,1,span);glass.close();
                    c.drawPath(glass,p);
                    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(.9f);p.setColor(bright?GOLD:SHADOW);
                    c.drawPath(glass,p);
                    Path curl=new Path();curl.moveTo(3,span);curl.quadTo(9,span*.6f,span,3);c.drawPath(curl,p);
                    c.restore();
                }
                p.setStyle(Paint.Style.FILL);p.setColor(bright?GOLD:SHADOW);
                diamond(c,p,w/2,3,2.2f);diamond(c,p,w/2,h-3,2.2f);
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
    /** The rose-and-lancet frieze is purely decorative; it adds no accessibility nodes. */
    static View frieze(Context context){
        View v=new View(context){
            private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c){
                float u=getResources().getDisplayMetrics().density,w=getWidth()/u,h=getHeight()/u;
                if(w<12||h<4)return;
                c.save();c.scale(u,u);
                p.setColor(KeyboundPalette.OXBLOOD);p.setStyle(Paint.Style.FILL);c.drawRect(0,0,w,h,p);
                float pitch=Math.max(12,h*.55f);
                int count=Math.max(1,(int)(w/pitch));
                float cell=w/count;
                for(int i=0;i<count;i++){
                    float x=i*cell,mid=x+cell/2;
                    Path arch=new Path();arch.moveTo(x+1,h-3);arch.lineTo(x+1,h*.53f);
                    arch.quadTo(x+1,h*.28f,mid,3);arch.quadTo(x+cell-1,h*.28f,x+cell-1,h*.53f);
                    arch.lineTo(x+cell-1,h-3);arch.close();
                    p.setStyle(Paint.Style.FILL);p.setColor(GLASS[i%GLASS.length]);c.drawPath(arch,p);
                    p.setColor(0xff21191b);p.setStrokeWidth(1.6f);p.setStyle(Paint.Style.STROKE);c.drawPath(arch,p);
                    c.drawLine(mid,4,mid,h-3,p);
                    p.setColor(GOLD);p.setStrokeWidth(.7f);c.drawPath(arch,p);
                }
                if(h>=24){
                    float r=Math.min(h/2-2,w/5),x=w/2,y=h/2;
                    p.setStyle(Paint.Style.FILL);p.setColor(0xff1d1518);c.drawCircle(x,y,r+1,p);
                    p.setColor(GOLD);c.drawCircle(x,y,r,p);
                    p.setColor(0xff24171d);c.drawCircle(x,y,r-1.3f,p);
                    for(int i=0;i<8;i++){
                        c.save();c.rotate(i*45,x,y);
                        p.setColor(GLASS[i%GLASS.length]);c.drawOval(x-r*.22f,y-r*.79f,x+r*.22f,y-r*.19f,p);
                        p.setStyle(Paint.Style.STROKE);p.setColor(GOLD);p.setStrokeWidth(.7f);c.drawOval(x-r*.22f,y-r*.79f,x+r*.22f,y-r*.19f,p);p.setStyle(Paint.Style.FILL);
                        c.restore();
                    }
                    p.setColor(KeyboundPalette.BRASS);diamond(c,p,x,y,r*.22f);
                }
                p.setStyle(Paint.Style.STROKE);p.setColor(GOLD);p.setStrokeWidth(1);
                c.drawLine(0,.5f,w,.5f,p);c.drawLine(0,h-.5f,w,h-.5f,p);c.restore();
            }
        };
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);return v;
    }
    static void heading(TextView view){view.setTypeface(Typeface.SERIF,Typeface.BOLD);}
    static void dress(AlertDialog dialog){
        if(dialog.getWindow()==null)return;
        Context context=dialog.getContext();
        // Keep the system's dialog mechanics, including list scrolling, buttons and IME.
        dialog.getWindow().setBackgroundDrawable(new InsetDrawable(glassFrame(context),dp(context,6)));
        dialog.getWindow().getDecorView().setPadding(dp(context,8),dp(context,8),dp(context,8),dp(context,8));
        int titleId=context.getResources().getIdentifier("alertTitle","id","android");
        View title=titleId==0?null:dialog.findViewById(titleId);
        if(title instanceof TextView){heading((TextView)title);((TextView)title).setTextColor(KeyboundPalette.BRASS);}
        for(int which:new int[]{AlertDialog.BUTTON_POSITIVE,AlertDialog.BUTTON_NEGATIVE,AlertDialog.BUTTON_NEUTRAL}){
            Button button=dialog.getButton(which);
            if(button!=null){
                button.setAllCaps(false);
                button.setBackground(new InsetDrawable(key(context,KeyboundPalette.OXBLOOD,true),dp(context,2)));
                button.setPadding(dp(context,10),button.getPaddingTop(),dp(context,10),button.getPaddingBottom());
                button.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{0xffae9788,KeyboundPalette.BRASS}));
            }
        }
    }
    static final class Builder extends AlertDialog.Builder {
        Builder(Context context){super(context);}
        @Override public AlertDialog show(){AlertDialog result=super.show();dress(result);return result;}
    }
}
