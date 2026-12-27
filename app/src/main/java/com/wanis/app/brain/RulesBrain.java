package com.wanis.app.brain;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The brain, on the phone, offline. Rule based and deliberately narrow: she
 * answers what she actually knows and says so when she does not understand.
 *
 * The manner is the persona in {@link Persona}, ported from his own prompt and
 * written for a voice: one or two sentences, Egyptian, feminine agreement
 * throughout, no markdown, no lists, no emoji, no assistant-speak, no invented
 * facts, and no blaming him when the recogniser mishears. Nothing here goes to a
 * network.
 */
public class RulesBrain implements BrainEngine {

    private static final Pattern MINUTES =
            Pattern.compile("بعد\\s+(\\d{1,3})\\s*(دقيق|دقايق|دقيقتين)");
    private static final Pattern HOURS =
            Pattern.compile("بعد\\s+(\\d{1,2})\\s*(ساعه|ساعات|ساعتين)");

    private String userName;

    @Override
    public Reply reply(String raw) {
        String t = normalize(raw);
        if (t.isEmpty()) return new Reply("مسمعتش. قول تاني.", "neutral");

        if (t.matches(".*(ازيك|عامله ايه|عامل ايه|اخبارك|اهلا|صباح الخير|مساء الخير).*")) {
            String who = userName == null ? "" : " يا " + userName;
            return new Reply("أهلاً" + who + ".", "happy");
        }
        if (t.matches(".*اسمي\\s+(.+)")) {
            Matcher m = Pattern.compile("اسمي\\s+(.+)").matcher(t);
            if (m.find()) {
                userName = m.group(1).trim();
                return new Reply("تشرفنا يا " + userName + ". هفتكرها.", "happy");
            }
        }
        if (t.matches(".*(مين عملك|مين اللي عملك|مين طورك|مين صاحبك).*")) {
            return new Reply("عبد الرحمن رضا عملني. أنا نور، جزء من نكسس.", "heart");
        }
        if (t.matches(".*(مين عبد الرحمن|مين صاحب المشروع|مين مطورك).*")) {
            return new Reply("عبد الرحمن رضا، مطور مصري، وهو اللي عملني.", "neutral");
        }
        if (t.matches(".*(اسمك ايه|انتي مين|مين انتي|انتي مين).*")) {
            return new Reply(Persona.WHO, "happy");
        }
        if (t.matches(".*(الساعه|الوقت).*")) {
            String time = new SimpleDateFormat("h:mm a", Locale.forLanguageTag("ar-EG")).format(new Date());
            return new Reply("الساعة " + time + ".", "neutral");
        }
        if (t.matches(".*(التاريخ|النهارده كام).*")) {
            String date = new SimpleDateFormat("EEEE d MMMM", Locale.forLanguageTag("ar-EG")).format(new Date());
            return new Reply("النهاردة " + date + ".", "neutral");
        }
        if (t.matches(".*(فكرني|ذكرني|نبهني).*")) {
            return reminder(t, raw);
        }
        if (t.matches(".*(نكته|ضحكني).*")) {
            return new Reply("واحد بخيل دخل مطعم قال للجرسون: الحساب. "
                    + "الجرسون قاله: إنت لسه ما طلبتش. قاله: عشان كده بسأل.", "happy");
        }
        if (t.matches(".*(بتعملي ايه|تعرفي تعملي ايه|بتعرفي تعملي ايه|امكانياتك).*")) {
            return new Reply("بسمعاك وبفكرك وبعرف الوقت، وبفتح التطبيقات والمنبه. مش بشوف، ومش بعمل صور.", "neutral");
        }
        if (t.matches(".*(بحبك|حبيبتي|انتي شاطره|انت شاطر).*")) {
            return new Reply("ده كلام كبير عليّا.", "heart");
        }
        if (t.matches(".*(اسف|معلش).*")) {
            return new Reply("معلش، حصل خير.", "sad");
        }
        if (t.matches(".*(شكرا|تسلم).*")) return new Reply("العفو.", "happy");
        if (t.matches(".*(سلام|باي).*")) return new Reply("سلام. هسيب الشاشة منورة.", "neutral");

        String project = Projects.line(t);
        if (project != null) return new Reply(project, "neutral");

        return new Reply("مسمعتش كويس. قول تاني.", "confused");
    }

    private Reply reminder(String t, String raw) {
        Matcher minutes = MINUTES.matcher(t);
        if (minutes.find()) {
            int n = Integer.parseInt(minutes.group(1));
            long at = System.currentTimeMillis() + n * 60000L;
            return new Reply("تمام، هفكرك بعد " + n + " دقيقة. " + clock(at), "happy", at, raw);
        }
        Matcher hours = HOURS.matcher(t);
        if (hours.find()) {
            int n = Integer.parseInt(hours.group(1));
            long at = System.currentTimeMillis() + n * 3600000L;
            return new Reply("تمام، هفكرك بعد " + n + " ساعة. " + clock(at), "happy", at, raw);
        }
        return new Reply("بعد قد إيه؟ قولي: فكرني بعد ١٠ دقايق.", "neutral");
    }

    private String clock(long at) {
        return "الساعة " + new SimpleDateFormat("h:mm a", Locale.forLanguageTag("ar-EG")).format(new Date(at)) + ".";
    }

    /** Normalise the Arabic that speech engines actually return. */
    public static String normalize(String input) {
        if (input == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : input.toCharArray()) {
            switch (c) {
                case 'أ': case 'إ': case 'آ': case 'ٱ': sb.append('ا'); break;
                case 'ى': sb.append('ي'); break;
                case 'ة': sb.append('ه'); break;
                case '؟': sb.append('?'); break;
                case '٠': sb.append('0'); break;
                case '١': sb.append('1'); break;
                case '٢': sb.append('2'); break;
                case '٣': sb.append('3'); break;
                case '٤': sb.append('4'); break;
                case '٥': sb.append('5'); break;
                case '٦': sb.append('6'); break;
                case '٧': sb.append('7'); break;
                case '٨': sb.append('8'); break;
                case '٩': sb.append('9'); break;
                default:
                    if (c >= '\u064B' && c <= '\u0652') break;
                    sb.append(c);
            }
        }
        return sb.toString().replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
    }
}
