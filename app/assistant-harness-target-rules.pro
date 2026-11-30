# Keep the framework instrumentation bridge. The benchmark and app share one R8 graph.
-keep class com.longzhousz.ami.AssistantHarnessComparison {
    public static void run(android.app.Instrumentation, android.os.Bundle);
}
