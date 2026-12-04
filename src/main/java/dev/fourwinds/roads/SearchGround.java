package dev.fourwinds.roads;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * The ground over the search area, on a lattice of 16 or 64 blocks. Each lattice point is asked of the generator
 * once, the first time the search reaches it. Near water the exact waterline is asked for separately, since a
 * narrow stream can slip between lattice points.
 */
final class SearchGround {
    static final byte WET=1, SEA=2, SHORE=4;
    private static final byte OUTSIDE=8, KNOWN=16, SOUNDED=32;
    private static final int CORRIDOR=96;
    private static final double COARSE_GRADE=0.35;
    private final RoutePlanner.Ground ground;
    final int i0,j0,w,h,spacing;
    private final Point a,b;
    private final double reach;
    private final List<Point> corridor;
    private final int[] height,occupied;
    private final byte[] flags;
    private final Map<Long,Boolean> waterline=new HashMap<>();

    SearchGround(Point a,Point b,double reach,RoutePlanner.Ground ground,int spacing,List<Point> corridor) {
        this.ground=ground;
        this.a=a; this.b=b; this.reach=reach; this.spacing=spacing; this.corridor=corridor;
        double cx=(a.x()+b.x())/2.0,cz=(a.z()+b.z())/2.0,r=reach/2+2*spacing;
        i0=(int)Math.floor((cx-r)/spacing); j0=(int)Math.floor((cz-r)/spacing);
        w=(int)Math.ceil(2*r/spacing)+2; h=w;
        height=new int[w*h]; occupied=new int[w*h]; flags=new byte[w*h];
    }

    // A lattice point is sounded the first time the search reaches it. Most of the ellipse never is.
    private byte known(int k) {
        byte f=flags[k];
        if ((f&KNOWN)!=0) return f;
        int x=(i0+k%w)*spacing,z=(j0+k/w)*spacing;
        if (Math.hypot(x-a.x(),z-a.z())+Math.hypot(x-b.x(),z-b.z())>reach+2*spacing) f=OUTSIDE;
        else {
            boolean wet=ground.wet(x,z);
            height[k]=ground.height(x,z);
            f=(byte)((wet?WET:0)|(wet && ground.sea(x,z)?SEA:0));
            // A stream or a strait narrower than the lattice can pass between its points. Halfway to the next
            // points on the fine lattice, water puts this point on the shore, where crossings are priced block
            // by block.
            int half=spacing/2;
            if (!wet && spacing==RouteSearch.LATTICE && (ground.wet(x+half,z) || ground.wet(x,z+half) || ground.wet(x+half,z+half))) f|=SHORE;
            // Buildings are a detail for the fine lattice; the coarse one only looks for water and sea.
            if (!wet && spacing==RouteSearch.LATTICE) occupied[k]=ground.occupied(x,z,height[k]);
        }
        flags[k]=f|=KNOWN;
        return f;
    }

    // Water beside a lattice point puts it on the shore, where the waterline may run between lattice points.
    private byte flags(int k) {
        byte f=known(k);
        if ((f&(SOUNDED|WET|OUTSIDE))!=0 || spacing!=RouteSearch.LATTICE) return f;
        int i=k%w,j=k/w;
        for (int dj=-1;dj<=1 && (f&SHORE)==0;dj++) for (int di=-1;di<=1;di++) {
            int ii=i+di,jj=j+dj;
            if (ii<0 || jj<0 || ii>=w || jj>=h) continue;
            if ((known(jj*w+ii)&WET)!=0) { f|=SHORE; break; }
        }
        flags[k]=f|=SOUNDED;
        return f;
    }

    int heightOf(int k) { known(k); return height[k]; }
    // Between coarse lattice points a slope says little about the line a road would take between the hills, so it
    // is charged as no steeper than COARSE_GRADE.
    double grade(double grade) { return RouteSearch.gradeCost(spacing>RouteSearch.LATTICE?Math.min(grade,COARSE_GRADE):grade); }
    int occupiedOf(int k) { known(k); return occupied[k]; }
    boolean is(int k,byte flag) { return (flags(k)&flag)!=0; }

    /** The array slot of a lattice point, or -1 off the search area. */
    int cell(int i,int j) {
        int ii=i-i0,jj=j-j0;
        if (ii<0 || jj<0 || ii>=w || jj>=h || (known(jj*w+ii)&OUTSIDE)!=0) return -1;
        if (corridor!=null && away(i*spacing,j*spacing)>CORRIDOR) return -1;
        return jj*w+ii;
    }

    // Distance from a point to the coarse line.
    private double away(int x,int z) {
        double best=Double.POSITIVE_INFINITY;
        for (int k=1;k<corridor.size();k++) {
            Point p=corridor.get(k-1),q=corridor.get(k);
            double dx=q.x()-p.x(),dz=q.z()-p.z(),len=dx*dx+dz*dz;
            double f=len==0?0:Math.max(0,Math.min(1,((x-p.x())*dx+(z-p.z())*dz)/len));
            best=Math.min(best,Math.hypot(x-(p.x()+f*dx),z-(p.z()+f*dz)));
        }
        return best;
    }
    private int nearest(double x,double z) {
        int i=(int)Math.round(x/spacing),j=(int)Math.round(z/spacing);
        int ii=Math.max(0,Math.min(w-1,i-i0)),jj=Math.max(0,Math.min(h-1,j-j0));
        return jj*w+ii;
    }
    /** Water at a point between lattice points: the nearest point's own water, or on the shore, the ground's. */
    boolean wetAt(double x,double z) {
        int k=nearest(x,z);
        return is(k,WET) || is(k,SHORE) && water((int)Math.round(x),(int)Math.round(z));
    }
    boolean seaCell(double x,double z) { return is(nearest(x,z),SEA); }
    boolean shoreCell(double x,double z) { return is(nearest(x,z),SHORE); }
    int occupiedCell(double x,double z) { return occupiedOf(nearest(x,z)); }

    /** Ground height between lattice points. */
    int height(double x,double z) {
        double fx=x/spacing-i0,fz=z/spacing-j0;
        int ii=Math.max(0,Math.min(w-2,(int)Math.floor(fx))),jj=Math.max(0,Math.min(h-2,(int)Math.floor(fz)));
        double u=Math.max(0,Math.min(1,fx-ii)),v=Math.max(0,Math.min(1,fz-jj));
        double top=heightOf(jj*w+ii)*(1-u)+heightOf(jj*w+ii+1)*u,bottom=heightOf((jj+1)*w+ii)*(1-u)+heightOf((jj+1)*w+ii+1)*u;
        return (int)Math.round(top*(1-v)+bottom*v);
    }

    /** Water at a block. Away from any wet or shore lattice point the answer is dry without asking the ground. */
    boolean wet(int x,int z) {
        int k=nearest(x,z);
        if (!is(k,WET) && !is(k,SHORE)) return false;
        return water(x,z);
    }

    /**
     * Water at a block, asked of the ground wherever it is. A stream or a strait narrower than the lattice can lie
     * between its points, so the crossings of a finished line are drawn from this.
     */
    boolean water(int x,int z) {
        int fx=Math.floorDiv(x,4)*4,fz=Math.floorDiv(z,4)*4;
        return waterline.computeIfAbsent(Column.key(fx,fz),key->ground.wet(fx,fz));
    }
}
