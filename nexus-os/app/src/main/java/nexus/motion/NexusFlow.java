package nexus.motion;

import static java.lang.Math.*;

/** Geometry in design units around (0,0). One instance per view. */
public final class NexusFlow {
    public static final int DURATION_MS=8000;
    public static final int DOTS=108;
    private static final double TAU=2*PI;
    public final int lines, steps;
    public final float[] xy;
    public final float[] dust=new float[DOTS*3];
    private final double[] cx, sy, s2, c2, s3, c3;
    private double phase, scale, twist, bloom;
    public float light, gradientX, gradientY;

    public NexusFlow(int lines,int steps) {
        if(lines<1 || lines>128 || steps<12 || steps>256) throw new IllegalArgumentException();
        this.lines=lines; this.steps=steps;
        xy=new float[2*steps];
        cx=new double[steps]; sy=new double[steps]; s2=new double[steps];
        c2=new double[steps]; s3=new double[steps]; c3=new double[steps];
        for(int k=0;k<steps;k++){
            double f=TAU*k/steps;
            cx[k]=cos(f); sy[k]=sin(f); s2[k]=sin(2*f); c2[k]=cos(2*f);
            s3[k]=sin(3*f); c3[k]=cos(3*f);
        }
        sample(0);
    }

    public void sample(double cycle){
        phase=TAU*(cycle-floor(cycle));
        scale=.985+.033*sin(phase*2);
        twist=.28*sin(phase);
        bloom=sin(phase*2-.6);
        light=(float)(.92+.08*bloom);
        gradientX=(float)(29*sin(phase));
        gradientY=(float)(22*cos(phase)-10);
        for(int j=0;j<DOTS;j++){
            double p=j*2.4+phase*(j%5==0?-1:1);
            double d=92+sin(j*170)*18+pow(j/(double)DOTS,2)*24+4*sin(phase*2+j);
            dust[j*3]=(float)(sin(p)*d);
            dust[j*3+1]=(float)(cos(p)*d*.85);
            dust[j*3+2]=(float)(.11+.37*(.5+.5*sin(phase*2+1.8*j)));
        }
    }

    /** Writes a single closed strand to xy and returns its opacity. */
    public float strand(int j){
        double q=TAU*j/lines;
        double u=q-phase,v=-2*q+2*phase+.4*sin(phase),w=q+.5-phase+twist;
        double a=13*cos(u), b=13*sin(u), c=6*cos(v), d=6*sin(v);
        double e=16*cos(w), h=16*sin(w), r0=65+8*cos(q);
        double dx=6*sin(q),dy=2*sin(phase+q);
        for(int k=0;k<steps;k++){
            double radius=r0+a*s3[k]+b*c3[k]+c*s2[k]+d*c2[k];
            xy[2*k]=(float)((radius*cx[k]+dx)*scale);
            xy[2*k+1]=(float)((radius*sy[k]+e*s2[k]+h*c2[k]+dy)*scale);
        }
        return (float)min(.86,(.46+.18*cos(q-phase)+.06*bloom)*sqrt(90.0/lines));
    }
}
