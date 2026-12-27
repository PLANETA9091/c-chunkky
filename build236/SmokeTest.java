public class SmokeTest {
    public static void main(String[] a) throws Exception {
        var url = new java.net.URL[]{ new java.io.File(a[0]).toURI().toURL() };
        var cl = new java.net.URLClassLoader(url, SmokeTest.class.getClassLoader());
        var c = Class.forName("com.planeta.crussty.DecoDriver", false, cl);
        System.out.println("loaded+verified: " + c);
        Class<?> cd = Class.forName("com.planeta.crussty.DecoDriver$CachedDeco", false, cl);
        var m1 = c.getDeclaredMethod("decoSnapSection$orig", int.class, int.class, int.class);
        var m2 = c.getDeclaredMethod("decoSnapSectionRange$orig", int.class, int.class, int.class, int.class);
        var m3 = c.getDeclaredMethod("decoHeightmaps$orig", int.class, int.class);
        var m4 = c.getDeclaredMethod("runChunk$orig", long.class, int.class, int.class,
            Class.forName("org.bukkit.generator.LimitedRegion", false, cl), cd);
        var m5 = c.getDeclaredMethod("decoSnapSection", int.class, int.class, int.class);
        var m6 = c.getDeclaredMethod("runChunk", long.class, int.class, int.class,
            Class.forName("org.bukkit.generator.LimitedRegion", false, cl), cd);
        System.out.println("orig methods ok: " + m1.getName() + " " + m2.getName() + " " + m3.getName() + " " + m4.getName());
        System.out.println("hooks ok: " + m5.getName() + " " + m6.getName());
        var fc = Class.forName("com.planeta.crussty.FrozenCache", false, cl);
        System.out.println("frozen ok: " + fc);
    }
}
