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
    private static final class Frame extends Drawable {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float u;
        private final int fill;
        private final boolean bright,glassBorder;
        Frame(Context c,int fill,boolean bright,boolean glassBorder){u=c.getResources().getDisplayMetrics().density;this.fill=fill;this.bright=bright;this.glassBorder=glassBorder;}
        @Override public void draw(Canvas c){
            Rect b=getBounds();float w=b.width()/u,h=b.height()/u;
            if(w<=0||h<=0)return;
            c.save();c.translate(b.left,b.top);c.scale(u,u);
            p.setStyle(Paint.Style.FILL);p.setColor(fill);c.drawRect(0,0,w,h,p);
            if(w>12&&h>12){
                if(glassBorder){
                    p.setStyle(Paint.Style.FILL);
                    for(int i=0;i<(int)Math.ceil(w/14);i++){
                        p.setColor(GLASS[i%GLASS.length]);
                        float l=i*14+1,r=Math.min(l+12,w-1);
                        if(r>l){c.drawRect(l,1,r,5,p);c.drawRect(l,h-5,r,h-1,p);}
                    }
                    for(int i=0;i<(int)Math.ceil(h/14);i++){
                        p.setColor(GLASS[(i+2)%GLASS.length]);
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
        @Override public int getOpacity(){return PixelFormat.OPAQUE;}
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
