import resstudio.core.*;
import java.util.Random;

public class AlgoTest {
    // standard normal CDF
    static double phi(double z){ return 0.5*erfc(-z/Math.sqrt(2)); }
    static double erfc(double x){ // Numerical Recipes erfc approx (1e-7)
        double z=Math.abs(x), t=1/(1+0.5*z);
        double r=t*Math.exp(-z*z-1.26551223+t*(1.00002368+t*(0.37409196+t*(0.09678418+t*(-0.18628806+t*(0.27886807+t*(-1.13520398+t*(1.48851587+t*(-0.82215223+t*0.17087277)))))))));
        return x>=0? r : 2-r;
    }
    /** pixel-integrated slanted edge; edge line x = x0 + tan(th)*y ; gaussian blur sigma (px) */
    static float[] edge(int w,int h,double deg,double sigma,double lo,double hi,double noise,boolean horiz,long seed){
        double th=Math.toRadians(deg), c=Math.cos(th), s=Math.sin(th);
        float[] d=new float[w*h]; Random rnd=new Random(seed); int S=12;
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            double acc=0;
            for(int j=0;j<S;j++)for(int i=0;i<S;i++){
                double px=x-0.5+(i+0.5)/S, py=y-0.5+(j+0.5)/S;
                double u = horiz? py : px, v = horiz? px : py;
                double dist=(u-(horiz?h:w)/2.0)*c - v*s; // signed distance to edge line through centre
                acc+=phi(dist/sigma);
            }
            double val=lo+(hi-lo)*acc/(S*S)+noise*rnd.nextGaussian();
            d[y*w+x]=(float)val;
        }
        return d;
    }
    static double sinc(double x){ return x==0?1:Math.sin(Math.PI*x)/(Math.PI*x); }
    static void run(String name,int w,int h,double deg,double sigma,double noise,boolean horiz,boolean flip){
        float[] d=edge(w,h,deg,sigma,flip?3000:200,flip?200:3000,noise,horiz,42);
        MTFSettings s=new MTFSettings();
        MTFResult r=SlantedEdgeMTF.analyze(d,w,h,s,0);
        double maxErr=0, maxErr2=0;
        for(int i=0;i<r.freq.length;i++){
            double f=r.freq[i]; double th=Math.toRadians(deg);
            double ana=Math.exp(-2*Math.PI*Math.PI*sigma*sigma*f*f)*Math.abs(sinc(f*Math.cos(th))*sinc(f*Math.sin(th)));
            double e=Math.abs(r.mtf[i]-ana);
            if(f<=0.5) maxErr=Math.max(maxErr,e); else if (f<=1.0) maxErr2=Math.max(maxErr2,e);
        }
        double f50=0; // analytic MTF50 by bisection
        double lo=0,hi=2; for(int k=0;k<60;k++){double m=(lo+hi)/2; double th=Math.toRadians(deg); double a=Math.exp(-2*Math.PI*Math.PI*sigma*sigma*m*m)*Math.abs(sinc(m*Math.cos(th))*sinc(m*Math.sin(th))); if(a>0.5)lo=m;else hi=m;} f50=lo;
        System.out.printf("%-28s angle=%6.2f (true %5.2f) horiz=%b rows=%d  maxErr(0-Nyq)=%.4f maxErr(Nyq-1)=%.4f  MTF50=%.4f (true %.4f) MTF@Nyq=%.3f FWHM=%.2f CNR=%.0f warn=%s%n",
            name,r.angleDeg,(horiz?-1:1)*deg,r.horizontalEdge,r.rowsUsed,maxErr,maxErr2,r.mtf50,f50,r.mtfAtNyquist,r.lsfFwhmPx,r.contrastToNoise,r.warnings);
    }
    public static void main(String[] a){
        run("vertical 3deg s=0.6",120,200,3,0.6,0,false,false);
        run("vertical 5deg s=1.0",120,160,5,1.0,0,false,false);
        run("vertical 2deg s=0.4 flip",100,300,2,0.4,0,false,true);
        run("horizontal 3deg s=0.8",200,120,3,0.8,0,true,false);
        run("vertical 3deg s=0.8 noise",120,200,3,0.8,15,false,false);
        run("vertical -4deg s=0.7",120,200,-4,0.7,0,false,false);
        run("vertical 3deg s=2.0",160,200,3,2.0,0,false,false);
    }
}
