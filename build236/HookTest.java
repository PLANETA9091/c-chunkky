public class HookTest {
    public static void main(String[] a) throws Exception {
        var c = Class.forName("com.planeta.crussty.FrozenCache");
        var m = c.getMethod("popHook", int.class, int.class, Class.forName("net.minecraft.server.level.WorldGenRegion"));
        m.invoke(null, 1, 2, (Object)null);
        m.invoke(null, 3, 4, (Object)null);
        System.out.println("popHook invoked twice, no exception");
        var m2 = c.getMethod("regionOf", Object.class);
        System.out.println("regionOf(null) = " + m2.invoke(null, (Object)null));
        var d = Class.forName("com.planeta.crussty.DecoDriver");
        System.out.println("DecoDriver loaded+verified");
    }
}
