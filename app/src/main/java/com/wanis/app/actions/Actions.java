package com.wanis.app.actions;

import android.app.Activity;
import android.view.KeyEvent;

import com.wanis.app.alarm.AlarmMath;
import com.wanis.app.brain.RulesBrain;
import com.wanis.app.permissions.Permissions;
import com.wanis.app.schedule.AlarmScheduler;
import com.wanis.app.schedule.AlarmStore;
import com.wanis.app.schedule.QueuedActionReceiver;


/**
 * What he asked for, as something the phone does.
 *
 * نور is a thing that does tasks, not a chat window: "شغل كذا", "افتح كذا",
 * "اعمل منبه", "كلم فلان", "ابعت رسالة". This router reads the utterance before
 * the brain does, because a command and a question are different requests - the
 * brain answers, the router acts.
 *
 * Level one only: intents and public APIs, no dangerous permission, no
 * accessibility service. Anything that needs one of those is answered honestly
 * with what is missing instead of a promise.
 */
public final class Actions {

    public static final class Outcome {
        public final String spoken;
        public final String expression;
        /** Set when the action was blocked by a permission he has not given. */
        public final String permission;

        Outcome(String spoken, String expression) {
            this(spoken, expression, null);
        }

        Outcome(String spoken, String expression, String permission) {
            this.spoken = spoken;
            this.expression = expression;
            this.permission = permission;
        }
    }

    private Actions() { }

    /** Null when this is not a command and the brain should answer it. */
    public static Outcome act(Activity activity, String heard) {
        if (heard == null) return null;
        String t = RulesBrain.normalize(heard);
        if (t.isEmpty()) return null;

        // A question is not a command. "الواي فاي شغال؟" must not open a panel;
        // only an imperative verb turns a question into an action.
        if (t.contains("?") && !Phrase.has(t, "اعمل ", "نبهني", "صحيني", "افتح ",
                "ابعت ", "اتصل ", "كلم ", "شغل ", "صور ", "مؤقت ", "منبه ")) {
            return null;
        }

        Outcome queued = queued(activity, t);
        if (queued != null) return queued;

        // What is set, and cancelling it, come before creating anything.
        if (has(t, "المنبهات اللي عندي", "عندي منبه", "المنبهات اللي مظبوطه", "ايه المنبهات")) {
            return new Outcome(listAlarms(activity), "neutral");
        }
        if (has(t, "الغي المنبه", "قفل المنبه", "الغي المنبهات", "قفل المنبهات")) {
            AlarmStore store = new AlarmStore(activity);
            int count = 0;
            for (AlarmStore.Alarm a : store.all()) {
                new AlarmScheduler(activity).cancel(a.id);
                count++;
            }
            return new Outcome(count == 0 ? "مفيش منبهات مظبوطة." : "قفلت " + count + " منبه.", "neutral");
        }

        if (has(t, "منبه", "الارم", "صحيني", "نبهني الساعه")) {
            int[] at = clock(t);
            if (at == null) return new Outcome("الساعة كام؟ قولي: صحيني 7 الصبح.", "neutral");
            // The clock app is the secondary option, only when he asks for it.
            if (has(t, "في الساعه", "في تطبيق الساعه", "في ساعة الموبايل")) {
                return new Outcome(DeviceActions.alarm(activity, at[0], at[1]), "happy");
            }
            String said = setAlarm(activity, at[0], at[1], has(t, "كل يوم", "يوميا"));
            if (said == null) {
                return new Outcome(Permissions.blockedSentence(activity, Permissions.EXACT_ALARM),
                        "neutral", Permissions.EXACT_ALARM);
            }
            return new Outcome(said, "happy");
        }

        if (has(t, "مؤقت", "موقت", "تايمر", "عد لي", "عدلى")) {
            int seconds = seconds(t);
            if (seconds <= 0) return new Outcome("قد إيه؟ قولي: مؤقت 10 دقايق.", "neutral");
            String said = startTimer(activity, seconds);
            if (said == null) {
                return new Outcome(Permissions.blockedSentence(activity, Permissions.EXACT_ALARM),
                        "neutral", Permissions.EXACT_ALARM);
            }
            return new Outcome(said, "happy");
        }

        if (has(t, "شغل الموسيقي", "شغل الاغاني", "شغل الاغنيه", "كمل الموسيقي", "شغل مزيكا")) {
            return new Outcome(DeviceActions.media(activity, KeyEvent.KEYCODE_MEDIA_PLAY), "happy");
        }
        if (has(t, "وقف الموسيقي", "اقفل الموسيقي", "وقف الاغاني", "وقف الصوت")) {
            return new Outcome(DeviceActions.media(activity, KeyEvent.KEYCODE_MEDIA_PAUSE), "neutral");
        }
        if (has(t, "الاغنيه اللي بعدها", "التالي", "اللي بعده")) {
            return new Outcome(DeviceActions.media(activity, KeyEvent.KEYCODE_MEDIA_NEXT), "neutral");
        }
        if (has(t, "الاغنيه اللي فاتت", "اللي فات", "السابق")) {
            return new Outcome(DeviceActions.media(activity, KeyEvent.KEYCODE_MEDIA_PREVIOUS), "neutral");
        }

        if (has(t, "علي الصوت", "ارفع الصوت", "خلي الصوت عالي")) {
            return new Outcome(DeviceActions.volume(activity, 1), "neutral");
        }
        if (has(t, "وطي الصوت", "نزل الصوت", "خفض الصوت")) {
            return new Outcome(DeviceActions.volume(activity, -1), "neutral");
        }
        if (has(t, "اكتم الصوت", "اسكت الصوت", "mute")) {
            return new Outcome(DeviceActions.volume(activity, 0), "neutral");
        }

        if (has(t, "الواي فاي", "wifi", "wi-fi", "الشبكه")) {
            return new Outcome(DeviceActions.panel(activity, "wifi"), "neutral");
        }
        if (has(t, "البلوتوث", "bluetooth")) {
            // No panel exists for bluetooth in API 34, and taking the screen is not
            // ours to do: say it plainly instead of opening the settings app.
            return new Outcome("مش مسموح لي أبدل البلوتوث لوحدي. الزرار في الشريط فوق.", "neutral");
        }
        if (has(t, "السطوع", "النور", "اضاءه الشاشه")) {
            int percent = brightness(t);
            if (percent > 0) {
                String said = DeviceActions.brightness(activity, percent);
                boolean blocked = said != null && said.startsWith("محتاجة إذن");
                return blocked
                        ? new Outcome(said, "neutral", Permissions.WRITE_SETTINGS)
                        : new Outcome(said, "neutral");
            }
            return new Outcome("قولي النسبة: السطوع ٤٠.", "neutral");
        }

        if (t.matches("^(صور|صوريني|خد صوره|افتح الكاميرا).*")) {
            return new Outcome(DeviceActions.camera(activity), "happy");
        }

        if (has(t, "اتصل", "كلم ") || t.startsWith("كلم")) {
            String number = digits(t);
            if (number != null) return new Outcome(DeviceActions.dial(activity, number), "neutral");
            return new Outcome("قولي الرقم وأنا أفتحه. مش بعرف أوصل لأرقامك من غير إذن.", "neutral");
        }

        if (has(t, "ابعت رساله", "ابعت رساله", "رساله ل", "sms")) {
            String number = digits(t);
            if (number == null) {
                return new Outcome("قولي الرقم: ابعت رسالة لـ 01000000000.", "neutral");
            }
            return new Outcome(DeviceActions.sms(activity, number, null), "neutral");
        }

        String open = after(t, "افتح ", "شغل ", "فتح ");
        if (open != null) {
            String pkg = AppIndex.resolve(activity, open);
            if (pkg != null) {
                String spoken = DeviceActions.openApp(activity, pkg);
                if (spoken != null) return new Outcome(spoken, "happy");
            }
            return new Outcome("مش لاقية تطبيق اسمه " + open + ".", "confused");
        }
        return null;
    }


    // ------------------------------------------------------- our own alarms

    /** An alarm we own: exact, ours to verify, ours to list back to him. */
    private static String setAlarm(Activity activity, int hour, int minute, boolean daily) {
        long at = AlarmMath.nextOccurrence(hour, minute, System.currentTimeMillis());
        AlarmStore store = new AlarmStore(activity);
        AlarmStore.Alarm alarm = store.add(at, hour, minute, daily,
                AlarmStore.KIND_ALARM, daily ? "كل يوم" : null);
        AlarmScheduler.Result result = new AlarmScheduler(activity).schedule(alarm);
        if (result == AlarmScheduler.Result.SCHEDULED) {
            return "ظبطت منبه " + AlarmMath.speak(hour, minute) + (daily ? " كل يوم." : ".");
        }
        store.remove(alarm.id);
        if (result == AlarmScheduler.Result.NEEDS_EXACT_ALARM_PERMISSION) {
            return null;   // the caller turns this into a sentence plus an offer
        }
        return "مقدرتش أظبط المنبه.";
    }

    private static String startTimer(Activity activity, int seconds) {
        long at = System.currentTimeMillis() + seconds * 1000L;
        AlarmStore store = new AlarmStore(activity);
        AlarmStore.Alarm timer = store.add(at, 0, 0, false, AlarmStore.KIND_TIMER, null);
        AlarmScheduler.Result result = new AlarmScheduler(activity).schedule(timer);
        if (result == AlarmScheduler.Result.SCHEDULED) {
            return "المؤقت شغال، " + AlarmMath.duration(seconds) + " من دلوقتي.";
        }
        store.remove(timer.id);
        if (result == AlarmScheduler.Result.NEEDS_EXACT_ALARM_PERMISSION) {
            return null;   // the caller offers the permission
        }
        return "مقدرتش أشغل المؤقت.";
    }

    /** Reading them back is the point of owning them. */
    private static String listAlarms(Activity activity) {
        java.util.List<AlarmStore.Alarm> all = new AlarmStore(activity).all();
        if (all.isEmpty()) return "مفيش منبهات مظبوطة.";
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (AlarmStore.Alarm a : all) {
            if (shown == 3) break;
            if (shown > 0) sb.append("، و");
            if (AlarmStore.KIND_TIMER.equals(a.kind)) {
                sb.append("مؤقت");
            } else {
                sb.append("منبه ").append(AlarmMath.speak(a.hour, a.minute));
                if (a.daily) sb.append(" كل يوم");
            }
            shown++;
        }
        sb.append(".");
        return sb.toString();
    }

    // ------------------------------------------------------------ scheduled

    /** "ابعت رسالة لـ 01... الساعة 7" and "افتح واتساب بعد 10 دقايق". */
    private static Outcome queued(Activity activity, String t) {
        boolean send = has(t, "ابعت", "رساله", "sms");
        String open = after(t, "افتح ", "شغل ", "فتح ");
        if (!send && open == null) return null;

        long at = when(t);
        if (at <= 0) return null;

        String target = null;
        String kind;
        if (send) {
            target = digits(t);
            if (target == null) return new Outcome("قولي الرقم والوقت: ابعت رسالة لـ 01000000000 الساعة 7.", "neutral");
            kind = QueuedActionReceiver.KIND_SMS;
        } else {
            target = AppIndex.resolve(activity, open);
            if (target == null) return new Outcome("مش لاقية تطبيق اسمه " + open + ".", "confused");
            kind = QueuedActionReceiver.KIND_OPEN_APP;
        }
        boolean ok = QueuedActionReceiver.schedule(activity, at, kind, target, null);
        if (!ok) return new Outcome("مقدرتش أظبط الميعاد. افتح إذن المنبهات من الإعدادات.", "neutral");
        String when = android.text.format.DateFormat.getTimeFormat(activity)
                .format(new java.util.Date(at));
        return new Outcome(send ? "تمام، هفتح الرسالة الساعة " + when + "."
                : "تمام، هفتح التطبيق الساعة " + when + ".", "happy");
    }

    /** Epoch millis for "بعد 10 دقايق" or "الساعة 7", or 0. */
    private static long when(String t) {
        int seconds = seconds(t);
        if (seconds > 0) return System.currentTimeMillis() + seconds * 1000L;
        int[] at = clock(t);
        if (at == null) return 0;
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, at[0]);
        c.set(java.util.Calendar.MINUTE, at[1]);
        c.set(java.util.Calendar.SECOND, 0);
        if (c.getTimeInMillis() <= System.currentTimeMillis()) {
            c.add(java.util.Calendar.DAY_OF_YEAR, 1);
        }
        return c.getTimeInMillis();
    }

    // --------------------------------------------------------------- parsing

    private static boolean has(String t, String... needles) { return Phrase.has(t, needles); }

    private static String after(String t, String... prefixes) { return Phrase.after(t, prefixes); }

    private static String digits(String t) { return Phrase.digits(t); }

    private static int[] clock(String t) { return Phrase.clock(t); }

    private static int seconds(String t) { return Phrase.seconds(t); }

    private static int brightness(String t) { return Phrase.percent(t); }
}
