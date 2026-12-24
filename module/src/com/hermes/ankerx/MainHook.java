package com.hermes.ankerx;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * AnkerX —— LSPosed entry point.
 *
 * Scope is ONLY the system "设备空间" app: com.heytap.mydevices
 * (ColorOS / realme UI). Nothing else is hooked.
 */
public class MainHook implements IXposedHookLoadPackage {

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) throws Throwable {
        if ("com.heytap.mydevices".equals(lp.packageName)) {
            MyDevices.install(lp.classLoader);
        }
    }
}
