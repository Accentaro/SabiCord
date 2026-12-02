package app.sabicord;

import android.app.AppComponentFactory;
import android.content.pm.ApplicationInfo;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/** Keeps the existing factory when Android refreshes an already bootstrapped LSPatch application. */
final class PatchFactory {
    private static final String STUB = "org.lsposed.lspatch.metaloader.LSPAppComponentFactoryStub";

    private PatchFactory() {}

    static void install(String packageName, Diagnostics diagnostics) {
        try {
            XposedHelpers.findAndHookMethod("android.app.LoadedApk", null, "createAppFactory",
                    ApplicationInfo.class, ClassLoader.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam call) {
                    ApplicationInfo app = (ApplicationInfo) call.args[0];
                    if (!packageName.equals(app.packageName)) return;
                    try {
                        if (!STUB.equals(XposedHelpers.getObjectField(app, "appComponentFactory"))) return;
                        Object factory = XposedHelpers.getObjectField(call.thisObject, "mAppComponentFactory");
                        // The stub's static initializer loads liblspatch again in the replacement classloader.
                        if (factory instanceof AppComponentFactory) {
                            call.setResult(factory);
                            diagnostics.info("Reused the LSPatch factory after an application info refresh");
                        }
                    } catch (Throwable error) {
                        diagnostics.error("LSPatch factory refresh", error);
                    }
                }
            });
            diagnostics.info("Installed the LSPatch factory refresh guard");
        } catch (Throwable error) {
            diagnostics.error("LSPatch factory hook", error);
        }
    }
}
