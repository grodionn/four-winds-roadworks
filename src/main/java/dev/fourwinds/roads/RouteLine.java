package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

/** Turns the jagged line of a search into one that looks laid by hand. */
final class RouteLine {
    private RouteLine() {}

    // Lattice steps make a jagged line. Join each point to the furthest one ahead that a straight stretch reaches for
    // about the same cost, so the road runs straight where the land allows and bends only where it must.
    static List<Point> pull(List<Point> line,SearchGround land) {
        var out=new ArrayList<Point>();
        int i=0;
        out.add(line.get(0));
        while (i<line.size()-1) {
            int best=i+1;
            double along=0;
            for (int j=i+1;j<line.size() && j<=i+24;j++) {
                along+=RouteSearch.stretch(line.get(j-1),line.get(j),land);
                if (j>i+1 && RouteSearch.stretch(line.get(i),line.get(j),land)<=along*1.04+2) best=j;
            }
            out.add(line.get(best));
            i=best;
        }
        return out;
    }

    // Over open level country a long straight stretch gets a gentle seeded bend, as old roads have.
    static List<Point> meander(List<Point> line,long salt,SearchGround land) {
        var out=new ArrayList<Point>();
        out.add(line.get(0));
        for (int i=1;i<line.size();i++) {
            Point p=line.get(i-1),q=line.get(i);
            double length=Math.hypot(q.x()-p.x(),q.z()-p.z());
            int bends=length>=112?(int)(length/96):0;
            for (int k=1;k<=bends;k++) {
                double f=k/(double)(bends+1);
                int amplitude=(int)Math.min(14,length/12);
                int off=roll(salt,p.x()+k,q.z()-k,2*amplitude+1)-amplitude;
                double nx=-(q.z()-p.z())/length,nz=(q.x()-p.x())/length;
                var straight=new Point((int)Math.round(p.x()+(q.x()-p.x())*f),(int)Math.round(p.z()+(q.z()-p.z())*f));
                var bent=new Point((int)Math.round(straight.x()+nx*off),(int)Math.round(straight.z()+nz*off));
                Point prev=out.get(out.size()-1);
                if (RouteSearch.stretch(prev,bent,land)<=RouteSearch.stretch(prev,straight,land)*1.1+4) out.add(bent);
            }
            out.add(q);
        }
        return out;
    }

    // Each bend is eased: the corner is cut a quarter of the way along each side, at most a dozen blocks.
    static List<Point> round(List<Point> line) {
        if (line.size()<3) return line;
        var out=new ArrayList<Point>();
        out.add(line.get(0));
        for (int i=1;i<line.size()-1;i++) {
            Point p=line.get(i-1),v=line.get(i),q=line.get(i+1);
            out.add(toward(v,p));
            out.add(toward(v,q));
        }
        out.add(line.get(line.size()-1));
        return out;
    }

    private static Point toward(Point v,Point to) {
        double length=Math.hypot(to.x()-v.x(),to.z()-v.z());
        if (length<1) return v;
        double cut=Math.min(length/4,12)/length;
        return new Point((int)Math.round(v.x()+(to.x()-v.x())*cut),(int)Math.round(v.z()+(to.z()-v.z())*cut));
    }

    /** The line as a chain of blocks, each one step (straight or diagonal) from the last. */
    static List<Point> raster(List<Point> line) {
        var chain=new ArrayList<Point>();
        chain.add(line.get(0));
        for (int i=1;i<line.size();i++) {
            Point p=line.get(i-1),q=line.get(i);
            int dx=q.x()-p.x(),dz=q.z()-p.z(),steps=Math.max(Math.abs(dx),Math.abs(dz));
            for (int k=1;k<=steps;k++) {
                var next=new Point(p.x()+(int)Math.round(dx*k/(double)steps),p.z()+(int)Math.round(dz*k/(double)steps));
                if (!next.equals(chain.get(chain.size()-1))) chain.add(next);
            }
        }
        return chain;
    }

    // The unit sideways direction of the chain at k, to the left for side -1 and to the right for side 1.
    static double[] normal(List<Point> chain,int k,int side) {
        Point p=chain.get(Math.max(0,k-4)),q=chain.get(Math.min(chain.size()-1,k+4));
        double dx=q.x()-p.x(),dz=q.z()-p.z(),length=Math.max(1e-9,Math.hypot(dx,dz));
        return new double[]{-dz/length*side,dx/length*side};
    }

    static int overWater(List<Point> line,SearchGround land) {
        int count=0;
        for (Point p:line) if (land.water(p.x(),p.z())) count++;
        return count;
    }
}
