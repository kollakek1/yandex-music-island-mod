package com.egorcek.ymmod.ui;

import android.app.Activity;
import android.view.ViewGroup;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

import com.egorcek.ymmod.Config;
import com.egorcek.ymmod.Log;

/** Цепляем панель к первому экрану, который покажет приложение. */
public final class PanelHook {

    private PanelHook() {
    }

    public static void install(LoadPackageParam lpparam) {
        XposedBridge.hookAllMethods(Activity.class, "onCreate", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Activity activity = (Activity) param.thisObject;
                if (activity == null) return;
                try {
                    Config.init(activity.getApplicationContext());
                    Panel.attach(activity);
                } catch (Throwable t) {
                    Log.e("panel attach", t);
                }
            }
        });
    }
}
