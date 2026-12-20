package dev.fourwinds.roads;

/** Relief on the new-world map. Heights are in blocks, relative to the local sea level. */
final class PreviewTerrain {
    private PreviewTerrain() {}

    // The client still has to render and accept input. Count all tile and road workers together.
    static int workers(int processors) { return Math.max(1,Math.min(4,processors/2)); }

    // An interactive 256-block tile starts with 8x8 aligned samples. Fine sampling
    // reuses every one of them. Unattended images and the shore margin keep their grid.
    static int initialStride(int target,boolean interactive) {
        return interactive || target!=1?8:4;
    }

    /** First-pass shading only. Read the four surrounding samples, preserving every
     * real node and clamping to the last known row/column at the edge of the map. */
    static void interpolate(int[] y,boolean[] wet,boolean[] known,int w,int margin,int edge,int stride) {
        int area=stride*stride;
        for (int z=0;z<edge;z+=stride) for (int x=0;x<edge;x+=stride) {
            int a=(z+margin)*w+x+margin;
            int b=known[a+stride]?a+stride:a;
            int c=known[a+stride*w]?a+stride*w:a;
            int d=known[a+stride*w+stride]?a+stride*w+stride:b!=a?b:c;
            for (int j=0;j<stride;j++) for (int i=0;i<stride;i++) {
                int aa=(stride-i)*(stride-j),bb=i*(stride-j),cc=(stride-i)*j,dd=i*j;
                int at=a+i+j*w;
                y[at]=Math.floorDiv(y[a]*aa+y[b]*bb+y[c]*cc+y[d]*dd+area/2,area);
                int water=(wet[a]?aa:0)+(wet[b]?bb:0)+(wet[c]?cc:0)+(wet[d]?dd:0);
                wet[at]=water*2>=area;
            }
        }
    }

    // The editor budgets logical processors, not a percentage of measured CPU time.
    static int editorWorkers(int processors,int mode) {
        int workers=switch (mode) {
            case 0 -> 1;
            case 1 -> processors/4;
            case 3 -> processors*3/4;
            case 4 -> processors-1;
            default -> processors/2;
        };
        return Math.max(1,workers);
    }

    // Leave at least one slot for the first visible terrain samples, even on a small CPU.
    static int earlyRoads(int workers,int mode) {
        if (workers<2 || mode<3) return 0;
        return mode==4?workers*2/3:Math.max(1,workers/3);
    }

    // High keeps one slot for terrain when needed. Turbo can use every idle slot for links.
    static int helpers(int mode,int free,int queued,boolean terrain) {
        if (mode<3) return 0;
        int spare=mode==3 && terrain?1:0;
        return Math.max(0,Math.min(queued,free-spare));
    }

    // On a steady initial view the plan thread can refine a tile while the pool is
    // busy with routes. Leave a processor for the game and never exceed four workers.
    static boolean canAssist(int processors,int workers,boolean limited) {
        return !limited && workers>=2 && workers<4 && processors>=workers+2;
    }

    interface Tiles { int[] get(int x,int z); }

    /** Fetch a tile once per visible tile row. At close zoom many rows use the very same terrain. */
    static void draw(int[] out,int width,int edge,double x0,double z0,double step,int unknown,Tiles tiles) {
        // Keep one source and one end coordinate per tile span. Project each column
        // once, then copy entire repeated rows and fill missing spans in one go.
        int[] column=new int[width],ends=new int[width],xs=new int[width];
        int spans=0;
        for (int i=0;i<width;i++) {
            int sx=(int)Math.floor(x0+(i+0.5)*step),tx=Math.floorDiv(sx,edge);
            if (i==0 || tx!=xs[spans-1]) xs[spans++]=tx;
            ends[spans-1]=i+1;
            column[i]=sx-tx*edge;
        }
        int[][] sources=new int[spans][];
        int previous=0,band=0;
        for (int j=0;j<out.length/width;j++) {
            int sz=(int)Math.floor(z0+(j+0.5)*step),offset=j*width;
            if (j>0 && sz==previous) {
                System.arraycopy(out,offset-width,out,offset,width);
                continue;
            }
            int tz=Math.floorDiv(sz,edge);
            if (j==0 || tz!=band) {
                for (int k=0;k<spans;k++) sources[k]=tiles.get(xs[k],tz);
                band=tz;
            }
            int row=(sz-tz*edge)*edge,start=0;
            for (int k=0;k<spans;k++) {
                int[] tile=sources[k];
                int end=ends[k];
                if (tile==null) java.util.Arrays.fill(out,offset+start,offset+end,unknown);
                else for (int i=start;i<end;i++) out[offset+i]=tile[row+column[i]];
                start=end;
            }
            previous=sz;
        }
    }

    static int water(float distance) {
        return mix(0x74C6C5,0x32618C,distance*(2-distance));
    }

    // Smooth only the heights used for lighting. A shoreline stays exactly where the picker finds it.
    static float[] smooth(int[] height,boolean[] wet,boolean[] known,int w) {
        var surface=new float[height.length];
        for (int z=1;z<w-1;z++) for (int x=1;x<w-1;x++) {
            int i=x+z*w;
            if (!known[i] || wet[i]) continue;
            int sum=0,weight=0;
            for (int dz=-1;dz<=1;dz++) for (int dx=-1;dx<=1;dx++) {
                int k=i+dz*w+dx;
                if (!known[k] || wet[k]) continue;
                int n=(2-Math.abs(dx))*(2-Math.abs(dz));
                sum+=n*height[k];
                weight+=n;
            }
            surface[i]=(float)sum/weight;
        }
        return surface;
    }

    // Look across whole pairs of samples: on the overview each reading fills a 2x2 square.
    // The longer baseline gives a ridge a lit side and a shadow even on broken ground.
    static int land(int h,int i,int w,int spacing,float[] surface,boolean[] wet,boolean[] known) {
        double dx=slope(i,1,spacing,surface,wet,known),dz=slope(i,w,spacing,surface,wet,known);
        double steep=Math.sqrt(dx*dx+dz*dz);
        double light=(0.57*dx+0.78*dz)/Math.sqrt(0.16+steep*steep);
        int low=mix(0xE8D69B,0x99BF70,(h-0.5)/2.5);
        int green=mix(low,0x507F58,(h-5)/26.0);
        int stone=mix(0x998E79,0xC2BDB0,(h-30)/42.0);
        int base=mix(green,stone,Math.max((h-30)/26.0,(steep-0.33)*1.9));
        base=mix(base,0xF7FAF8,(h-66-12*steep)/20.0);
        return light>0?mix(base,0xFFF5CC,light*0.52):mix(base,0x203550,-light*0.68);
    }

    private static double slope(int i,int step,int spacing,float[] surface,boolean[] wet,boolean[] known) {
        double rise=0;
        for (int d=2;d<=4;d+=2) {
            int a=i-step*d,b=i+step*d;
            float lo=known[a] && !wet[a]?surface[a]:surface[i];
            float hi=known[b] && !wet[b]?surface[b]:surface[i];
            rise+=(hi-lo)/d;
        }
        return rise/(4*spacing);
    }

    static int mix(int a,int b,double t) {
        int f=(int)(Math.max(0,Math.min(1,t))*256),g=256-f;
        int rb=((a&0xff00ff)*g+(b&0xff00ff)*f)>>>8;
        int green=((a&0xff00)*g+(b&0xff00)*f)>>>8;
        return 0xff000000|(rb&0xff00ff)|(green&0xff00);
    }
}
