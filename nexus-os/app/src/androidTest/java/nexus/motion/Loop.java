package nexus.motion;
import java.util.Arrays;
public final class Loop{
 public static void main(String[]args){
  NexusFlow f=new NexusFlow(90,160);
  float[] dots=f.dust.clone(); float[][] first=new float[90][];
  double extent=0;
  for(int n=0;n<=240;n++){
   f.sample(n/240.0);
   if(n==240&&!Arrays.equals(dots,f.dust))throw new AssertionError();
   for(int j=0;j<f.lines;j++){
    float alpha=f.strand(j);
    if(!(alpha>0 && alpha<=1))throw new AssertionError();
    if(n==0)first[j]=f.xy.clone();
    if(n==240&&!Arrays.equals(first[j],f.xy))throw new AssertionError();
    for(float x:f.xy){
     if(!(Math.abs(x)<120))throw new AssertionError();
     extent=Math.max(extent,Math.abs(x));
    }
   }
  }
  System.out.println("Loop geometry OK, max axis extent="+extent);
 }
}
