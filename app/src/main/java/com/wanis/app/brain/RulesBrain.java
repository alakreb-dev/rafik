package com.wanis.app.brain;

import com.wanis.app.memory.MemoryApi;
import com.wanis.app.memory.MemoryBrain;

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
    /** How many times he has said the slogan this session; it changes the answer. */
    private int sloganCount;
    private final MemoryBrain memory;

    public RulesBrain() {
        this(null);
    }

    public RulesBrain(MemoryApi store) {
        this.memory = store == null ? null : new MemoryBrain(store);
    }

    @Override
    public Reply reply(String raw) {
        String t = normalize(raw);
        if (t.isEmpty()) return new Reply("معلش، قولي تاني.", "neutral");

        // Her slogan. The recogniser will mangle it, so this matches the
        // distinctive words and the shape of the sentence, not the exact string.
        // Heard any number of times; never spoken unless he says it first.
        // Memory first: what he told her before outranks anything she would guess.
        if (memory != null) {
            Reply remembered = memory.handle(t, raw);
            if (remembered != null) return remembered;
        }

        if (isSlogan(t)) {
            String line = Persona.SLOGAN_REPEATS[sloganIndex()];
            boolean first = sloganCount == 0;
            sloganCount++;
            if (first) {
                // Two utterances: the pause after his line is a real pause.
                return new Reply(line, "happy",
                        new String[]{Persona.INTRO_OPEN, Persona.INTRO_REST});
            }
            // The face carries the joke as much as the words do.
            return new Reply(line, sloganCount > 3 ? "content" : "happy");
        }

        // A greeting is only a greeting when that is all it is. "إزيك يا نور، عايز
        // أعرف حاجة" is a question with a hello in front of it, and answering
        // "أهلاً" to it is what made her feel like a stranger.
        if (isGreetingOnly(t)) {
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
        // His real name only when asked for it explicitly; otherwise العقرب.
        if (t.matches(".*(اسمه الحقيقي|الاسم الحقيقي|مين عبد الرحمن|عبد الرحمن رضا مين|اسم العقرب الحقيقي).*")) {
            return new Reply("عبد الرحمن رضا. ده الاسم الحقيقي.", "neutral");
        }
        if (t.matches(".*(مين عملك|مين اللي عملك|مين طورك|مين مطورك|مين صاحبك|مين العقرب).*")) {
            return new Reply("من تطوير العقرب.", "happy");
        }
        // Patterns are written in the normalised form the recogniser produces
        // (ى -> ي, ة -> ه), which is what this text has already been through.
        if (t.matches(".*(هيبقي ليكي جسم|هيبقي عندك جسم|عندك جسم|لكي جسم|هتكوني روبوت|"
                + "انتي روبوت ولا تطبيق|هتبقي روبوت|هتبقي اله).*")) {
            return new Reply(SelfState.aboutBody(), "happy");
        }
        if (t.matches(".*(بتشوفي|بتشوف|شايفة|عندك عين|بتصوري).*")) {
            return new Reply(SelfState.aboutSenses(), "neutral");
        }
        if (t.matches(".*(اسمك ايه|انتي مين|مين انتي|انتي مين).*")) {
            // Asked who she is, the introduction is the answer - his own line, not
            // the slogan echo, which only makes sense after he says it.
            return new Reply(Persona.INTRO_REST, "happy");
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

        return new Reply("معلش، مش وصلني. قولي تاني.", "confused");
    }

    /**
     * "مش كل اللي بيتكلم بيفهم" - and the versions the recogniser turns it into.
     * Two distinctive words plus a short utterance is enough; a long sentence that
     * happens to contain them is a conversation, not the phrase.
     */
    /**
     * The ladder: his line first, then shorter and more amused, then the last
     * three in rotation so no two consecutive answers are the same.
     */
    private int sloganIndex() {
        int ladder = Persona.SLOGAN_REPEATS.length;
        if (sloganCount < ladder) return sloganCount;
        return ladder - 3 + (sloganCount % 3);
    }

    /**
     * True when the whole utterance is a hello: short, and with nothing in it that
     * asks for something. Anything longer falls through to a real answer.
     */
    static boolean isGreetingOnly(String t) {
        if (!t.matches(".*(ازيك|عامله ايه|عامل ايه|اخبارك|اهلا|صباح الخير|مساء الخير|سلام).*")) {
            return false;
        }
        if (t.matches(".*(عايز|عاوز|محتاج|قوليلي|قوللي|فين|امتي|ليه|ازاي|ايه|كام|ممكن|"
                + "ساعدني|فكرني|نبهيني|افتحي|وريني|[?؟]).*")) {
            return false;
        }
        return t.length() <= 24;
    }

    private static boolean isSlogan(String t) {
        String flat = t.replace("?", "").replace("!", "").replace(".", "").trim();
        boolean talks = flat.contains("بيتكلم") || flat.contains("بتكلم") || flat.contains("بنتكلم");
        boolean understands = flat.contains("بيفهم") || flat.contains("بفهم") || flat.contains("يفهم");
        if (!talks || !understands) return false;
        return flat.length() <= 45;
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
