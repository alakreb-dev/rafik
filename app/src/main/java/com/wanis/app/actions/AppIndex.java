package com.wanis.app.actions;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import com.wanis.app.brain.RulesBrain;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Turning what he says into a package name.
 *
 * Android 11+ hides other apps unless the manifest declares what we are looking
 * for, so the launcher query is declared in <queries>. The index is built once
 * from the launcher entries, plus a short alias table for the names people
 * actually say - the label of the WhatsApp app is "WhatsApp", and he says
 * "واتساب".
 */
public final class AppIndex {

    private static final Map<String, String> ALIASES = new HashMap<>();

    static {
        ALIASES.put("واتساب", "com.whatsapp");
        ALIASES.put("واتس اب", "com.whatsapp");
        ALIASES.put("whatsapp", "com.whatsapp");
        ALIASES.put("فيسبوك", "com.facebook.katana");
        ALIASES.put("فيس بوك", "com.facebook.katana");
        ALIASES.put("يوتيوب", "com.google.android.youtube");
        ALIASES.put("youtube", "com.google.android.youtube");
        ALIASES.put("تليجرام", "org.telegram.messenger");
        ALIASES.put("تلجرام", "org.telegram.messenger");
        ALIASES.put("انستجرام", "com.instagram.android");
        ALIASES.put("انستقرام", "com.instagram.android");
        ALIASES.put("تيك توك", "com.zhiliaoapp.musically");
        ALIASES.put("جيميل", "com.google.android.gm");
        ALIASES.put("الايميل", "com.google.android.gm");
        ALIASES.put("خرايط", "com.google.android.apps.maps");
        ALIASES.put("الخرايط", "com.google.android.apps.maps");
        ALIASES.put("كروم", "com.android.chrome");
        ALIASES.put("المتصفح", "com.android.chrome");
        ALIASES.put("الاعدادات", "com.android.settings");
        ALIASES.put("اعدادات", "com.android.settings");
        ALIASES.put("الساعه", "com.android.deskclock");
        ALIASES.put("المنبه", "com.android.deskclock");
        ALIASES.put("الحاسبه", "com.android.calculator2");
        ALIASES.put("الكاميرا", "com.android.camera");
        ALIASES.put("المعرض", "com.google.android.apps.photos");
        ALIASES.put("الصور", "com.google.android.apps.photos");
        ALIASES.put("الرسايل", "com.google.android.apps.messaging");
        ALIASES.put("التليفون", "com.android.dialer");
        ALIASES.put("سبوتيفاي", "com.spotify.music");
        ALIASES.put("فودافون كاش", "com.vodafone.mobile.wallet");
    }

    private static Map<String, String> byLabel = null;

    private AppIndex() { }

    /** Package for a spoken app name, or null when nothing matches. */
    public static String resolve(Context context, String spoken) {
        String key = RulesBrain.normalize(spoken)
                .replace("تطبيق ", "")
                .replace("برنامج ", "")
                .replace("ابليكيشن ", "")
                .trim();
        if (key.isEmpty()) return null;

        String direct = ALIASES.get(key);
        if (direct != null && installed(context, direct)) return direct;

        Map<String, String> index = labels(context);
        String hit = index.get(key);
        if (hit != null) return hit;
        for (Map.Entry<String, String> e : index.entrySet()) {
            if (e.getKey().contains(key) || key.contains(e.getKey())) return e.getValue();
        }
        for (Map.Entry<String, String> e : ALIASES.entrySet()) {
            if (key.contains(e.getKey()) && installed(context, e.getValue())) return e.getValue();
        }
        return null;
    }

    private static boolean installed(Context context, String pkg) {
        try {
            context.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static synchronized Map<String, String> labels(Context context) {
        if (byLabel != null) return byLabel;
        Map<String, String> map = new HashMap<>();
        PackageManager pm = context.getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(launcher, 0);
        for (ResolveInfo info : apps) {
            if (info.activityInfo == null) continue;
            CharSequence label = info.loadLabel(pm);
            if (label == null) continue;
            String key = RulesBrain.normalize(label.toString());
            if (!key.isEmpty()) map.put(key, info.activityInfo.packageName);
        }
        byLabel = map;
        return map;
    }
}
