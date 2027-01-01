package nexus.motion;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.*;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/** Decorative view. Call setActive(false) outside the visible, resumed screen. */
public final class NexusWaveView extends View {
    private static final int[] COLORS={0xffd90023,0xffff3848,0xffffd1ca,0xffff263d,0xffbd0016};
    private NexusFlow flow;
    private long slow,counted;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    private final Matrix matrix=new Matrix();
    public enum Mode { IDLE, THINKING, LISTENING, EXECUTING, ERROR }
    private Mode mode=Mode.IDLE;
    private float level, target;
    private long last;
    private double phaseMs;
    private static LinearGradient ramp(int... colors){
        return new LinearGradient(-87,-44,87,44,colors,
            new float[]{0,.27f,.52f,.7f,1},Shader.TileMode.CLAMP);
    }
    private final LinearGradient[] bands={
        ramp(COLORS),
        ramp(0xffab0015,0xfffa0920,0xffffe9e8,0xffff606b,0xffa60112),
        ramp(0xffd0002a,0xffff465d,0xfffff7f7,0xffff7882,0xffb40221),
        ramp(0xffae0f10,0xfffb2625,0xffffe0d7,0xffff483c,0xffcf080a),
        ramp(0xff7b1216,0xffb52333,0xffffc5c5,0xffdb3f44,0xff7d1118)
    };
    public void setMode(Mode next){
        if(next==null)next=Mode.IDLE;
        if(next==mode)return;
        mode=next;
        target=level=0;
        refreshMotion();
    }
    /** Optional local level, already normalized by the existing voice UI. */
    public void setVoiceLevel(float value){
        if(mode==Mode.LISTENING)target=Float.isNaN(value)?0:Math.min(1f,Math.max(0f,value));
    }
    private final RadialGradient glow=new RadialGradient(0,0,141,
            new int[]{0x76940012,0x4250000b,0x00070506},new float[]{0,.56f,1},Shader.TileMode.CLAMP);
    private final PowerManager power;
    private boolean active=true,reduce,registered,running;
    private long frames,drawNanos;
    public Mode mode(){return mode;}
    /** Verdadero si el último dibujo dejó pedido el siguiente. */
    public boolean isRunning(){return running;}
    public long frames(){return frames;}
    public int lines(){return flow.lines;}
    /** Tiempo medio que ocupa preparar un dibujo en el hilo de la pantalla. */
    public double averageDrawMs(){return frames==0?0:drawNanos/1e6/frames;}

    private final BroadcastReceiver policy=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent event){refreshMotion();}
    };
    public NexusWaveView(Context c){this(c,null);}
    public NexusWaveView(Context c,AttributeSet attrs){this(c,attrs,0);}
    public NexusWaveView(Context c,AttributeSet attrs,int style){this(c,attrs,style,90,160);}
    /** Menos líneas para el tamaño compacto, donde no se distinguirían. */
    public NexusWaveView(Context c,int lines,int steps){
        this(c,null,0,lines,steps);
        // Decenas de trazos distintos en unos 100 píxeles obligan a la GPU a rehacer sus máscaras en cada dibujo: el emulador de Android 15 y 16
        // llegaba a cerrarse. A este tamaño, dibujarlo en memoria cuesta muy poco y evita ese riesgo.
        setLayerType(LAYER_TYPE_SOFTWARE,null);
    }
    private NexusWaveView(Context c,AttributeSet attrs,int style,int lines,int steps){
        super(c,attrs,style);
        flow=new NexusFlow(lines,steps);
        power=(PowerManager)c.getSystemService(Context.POWER_SERVICE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setActive(boolean value){if(active!=value){active=value;refreshMotion();}}
    public void setReducedMotion(boolean value){if(reduce!=value){reduce=value;refreshMotion();}}
    public void refreshMotion(){if(isAttachedToWindow())invalidate();}

    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();
        if(!registered && Build.VERSION.SDK_INT>=21){
            IntentFilter filter=new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            if(Build.VERSION.SDK_INT>=33) getContext().registerReceiver(policy,filter,Context.RECEIVER_NOT_EXPORTED);
            else getContext().registerReceiver(policy,filter);
            registered=true;
        }
        refreshMotion();
    }
    @Override protected void onDetachedFromWindow(){
        pauseClock();
        if(registered){getContext().unregisterReceiver(policy);registered=false;}
        super.onDetachedFromWindow();
    }
    @Override protected void onVisibilityChanged(View changed,int visibility){
        super.onVisibilityChanged(changed,visibility);
        if(visibility!=VISIBLE)pauseClock();
        else refreshMotion();
    }
    @Override protected void onWindowVisibilityChanged(int visibility){
        super.onWindowVisibilityChanged(visibility);
        if(visibility!=VISIBLE)pauseClock();
        else refreshMotion();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(!focused)pauseClock();
        refreshMotion();
    }
    private void pauseClock(){running=false;}
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        long began=System.nanoTime();
        long now=SystemClock.uptimeMillis();
        boolean animate=active && !reduce && isShown() && isAttachedToWindow()
                && getWindowVisibility()==VISIBLE && hasWindowFocus() && !isInEditMode()
                && (Build.VERSION.SDK_INT<26 || ValueAnimator.areAnimatorsEnabled())
                && (Build.VERSION.SDK_INT<21 || power==null || !power.isPowerSaveMode());
        long step=animate && running ? Math.max(0L, Math.min(100L,now-last)) : 0L;
        if(animate && running && flow.lines>56){
            // Si el teléfono no llega, se dibujan menos líneas. Se decide una vez, con dos segundos de margen.
            slow+=now-last;
            if(++counted==45){if(slow/counted>60)flow=new NexusFlow(56,112);counted=slow=0;}
        }else counted=slow=0;
        last=now;
        running=animate;
        double speed=mode==Mode.THINKING?1.8:mode==Mode.EXECUTING?1.25:mode==Mode.ERROR?.6:1;
        phaseMs=(phaseMs+speed*step)%NexusFlow.DURATION_MS;
        double cycle=phaseMs/NexusFlow.DURATION_MS;
        flow.sample(cycle);
        LinearGradient band=bands[mode.ordinal()];
        float pulse=1f;
        if(animate && mode==Mode.LISTENING){
            level+=(target-level)*(1f-(float)Math.exp(-step/100.0));
            target*=(float)Math.exp(-step/300.0);
            pulse+=.105f*level;
        }else if(animate && mode==Mode.EXECUTING){
            pulse+=.034f*(float)Math.sin(8*Math.PI*cycle);
        }

        float unit=Math.min(getWidth()/280f,getHeight()/240f);
        if(unit<=0)return;
        int saved=canvas.save();
        canvas.translate(getWidth()/2f,getHeight()/2f);
        canvas.scale(unit,unit);
        pen.setStyle(Paint.Style.FILL);
        pen.setShader(glow);
        pen.setAlpha((int)(flow.light*255));
        canvas.drawCircle(0,0,141,pen);
        pen.setShader(null);
        for(int j=0;j<NexusFlow.DOTS;j++){
            pen.setColor(j%3==0?0xffff6973:0xffff5361);
            pen.setAlpha((int)(flow.dust[3*j+2]*255));
            canvas.drawCircle(flow.dust[3*j],flow.dust[3*j+1],j%4==0?1f:.52f,pen);
        }
        canvas.scale(pulse,pulse);
        matrix.setTranslate(flow.gradientX,flow.gradientY);
        band.setLocalMatrix(matrix);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(.85f);
        pen.setShader(band);
        for(int j=0;j<flow.lines;j++){
            pen.setAlpha((int)(flow.strand(j)*255));
            path.rewind();
            path.moveTo(flow.xy[0],flow.xy[1]);
            for(int k=1;k<flow.steps;k++)path.lineTo(flow.xy[k*2],flow.xy[k*2+1]);
            path.close();
            canvas.drawPath(path,pen);
        }
        canvas.restoreToCount(saved);
        frames++;
        drawNanos+=System.nanoTime()-began;
        if(animate)postInvalidateDelayed(33L);
    }
}
