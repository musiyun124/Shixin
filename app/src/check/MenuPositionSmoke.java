import java.lang.reflect.*;

/** Exercise the bundled COUI position provider with fixed button bounds, no Activity needed. */
public final class MenuPositionSmoke {
    static long size(int width,int height){return ((long)width << 32) | (height & 0xffffffffL);}
    public static void main(String[] args) {
        try {
            Class<?> density = Class.forName("androidx.compose.ui.unit.Density");
            Object unit = Class.forName("androidx.compose.ui.unit.DensityKt").getMethod("Density",float.class,float.class).invoke(null,1f,1f);
            Class<?> provider = Class.forName("com.itos.coui.menu.CouiMenuPositionProvider");
            Constructor<?> constructor=provider.getDeclaredConstructor(long.class,density);
            constructor.setAccessible(true);
            Object placement=constructor.newInstance(size(0,Float.floatToIntBits(4f)),unit);
            Class<?> rect=Class.forName("androidx.compose.ui.unit.IntRect");
            Constructor<?> bounds=rect.getConstructor(int.class,int.class,int.class,int.class);
            Object ltr=Class.forName("androidx.compose.ui.unit.LayoutDirection").getField("Ltr").get(null);
            Method calculate=null;
            for(Method method:provider.getDeclaredMethods())if(method.getName().startsWith("calculatePosition-"))calculate=method;
            if(calculate==null)throw new AssertionError("No button position method");
            for(int screen:new int[]{320,400,480})for(int top:new int[]{168,690}) {
                int right=screen-16;
                Object button=bounds.newInstance(right-92,top,right,top+48);
                long position=(Long)calculate.invoke(placement,button,size(screen,800),ltr,size(158,164));
                int x=(int)(position>>32),y=(int)position;
                // COUI applies the same +4dp Y offset after choosing the lower or upper edge.
                // The upper placement may overlap padding, never the button label (8dp inset).
                int expectedY = (top==168 ? top+48 : top-164)+4;
                if(x+158!=right || y!=expectedY || (top==690 && y+164>top+8) || y<0 || y+164>800)
                    throw new AssertionError("width="+screen+" top="+top+" result="+x+","+y);
            }
            System.out.println("ART: COUI button placement, right alignment, 4dp gap and lower-edge fallback OK");
        }catch(Throwable t){t.printStackTrace(System.out);System.exit(1);}
    }
}
