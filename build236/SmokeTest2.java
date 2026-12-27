public class SmokeTest2 {
    public static void main(String[] a) throws Exception {
        Class<?> c = Class.forName("com.planeta.crussty.DecoDriver", false, SmokeTest2.class.getClassLoader());
        System.out.println("loaded+verified: " + c);
        int n = c.getDeclaredMethods().length;
        System.out.println("methods enumerated: " + n);
        Class<?> fc = Class.forName("com.planeta.crussty.FrozenCache", false, SmokeTest2.class.getClassLoader());
        System.out.println("frozen: " + fc);
        Class<?> cd = Class.forName("com.planeta.crussty.DecoDriver$CachedDeco", false, SmokeTest2.class.getClassLoader());
        System.out.println("cacheddeco: " + cd);
        var m = c.getDeclaredMethod("runChunk$orig", long.class, int.class, int.class,
            Class.forName("org.bukkit.generator.LimitedRegion"), cd);
        System.out.println("runChunk$orig: " + m);
        var m2 = c.getDeclaredMethod("decoSnapSection", int.class, int.class, int.class);
        System.out.println("hook: " + m2);
    }
}
