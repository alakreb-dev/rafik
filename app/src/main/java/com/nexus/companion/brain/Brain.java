package com.nexus.companion.brain;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The brain, on the phone, offline. Rule based and deliberately narrow: it
 * answers what it actually knows and says so when it does not understand. No
 * network call, ever.
 */
public class Brain {

    public static class Reply {
        public final String text;
        public final String expression;   // neutral | happy | annoyed | surprised
        public final long reminderAt;     // 0 when it is not a reminder
        public final String reminderText;

        Reply(String text, String expression) { this(text, expression, 0L, null); }

        Reply(String text, String expression, long reminderAt, String reminderText) {
            this.text = text;
            this.expression = expression;
            this.reminderAt = reminderAt;
            this.reminderText = reminderText;
        }
    }

    private static final Pattern MINUTES =
            Pattern.compile("بعد\\s+(\\d{1,3})\\s*(دقيق|دقايق|دقيقتين)");
    private static final Pattern HOURS =
            Pattern.compile("بعد\\s+(\\d{1,2})\\s*(ساعه|ساعات|ساعتين)");

    private String userName;

    public Reply reply(String raw) {
        String t = normalize(raw);
        if (t.isEmpty()) return new Reply("معلش، مسمعتش حاجة.", "neutral");

        if (t.matches(".*(ازيك|عامل ايه|اخبارك|اهلا|صباح الخير|مساء الخير).*")) {
            String who = userName == null ? "" : " يا " + userName;
            return new Reply("أهلاً" + who + ". أنا سامعك.", "happy");
        }
        if (t.matches(".*اسمي\\s+(.+)")) {
            Matcher m = Pattern.compile("اسمي\\s+(.+)").matcher(t);
            if (m.find()) {
                userName = m.group(1).trim();
                return new Reply("تشرفنا يا " + userName + ".", "happy");
            }
        }
        if (t.matches(".*(اسمك ايه|انت مين).*")) {
            return new Reply("أنا رفيق. وش على الشاشة، بسمعك وأرد عليك.", "happy");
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
            return new Reply("مرة واحد بخيل دخل مطعم، قال للجرسون: الحساب لو سمحت. "
                    + "الجرسون قاله: إنت لسه ما طلبتش. قاله: عشان كده بسأل.", "happy");
        }
        if (t.matches(".*(بتعمل ايه|تعرف تعمل ايه).*")) {
            return new Reply("بسمعك، برد عليك، بفكرك، وبفتكر اللي بتقوله. مش بشوف، "
                    + "ومش بفتح تطبيقات ولا ببعت رسايل.", "neutral");
        }
        if (t.matches(".*(بحبك|حبيبي|انت شاطر).*")) {
            return new Reply("ده كلام كبير عليّا. خليني أستاهله.", "heart");
        }
        if (t.matches(".*(اسف|معلش).*")) {
            return new Reply("مفيش مشكلة. أنا هنا.", "sad");
        }
        if (t.matches(".*(شكرا|تسلم).*")) return new Reply("العفو.", "happy");
        if (t.matches(".*(سلام|باي).*")) return new Reply("سلام. أنا هنا.", "neutral");

        return new Reply("مش فاهم قصدك بالظبط. أعرف الوقت والتاريخ، أفكرك بحاجة، "
                + "وأقول نكتة. جرّب واحد من دول.", "confused");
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
        return new Reply("قولي بعد قد إيه: مثلاً «فكرني بعد ١٠ دقايق».", "neutral");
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
