package com.wanis.app.brain;

/**
 * What kind of thing he just said, decided before any network call.
 *
 * This is the part of his project that is genuinely clever: most of what someone
 * says to a companion is not a question for a model. It is an action, a thing to
 * remember, a thing to recall, a greeting, or the slogan. Routing those first
 * means the model is only asked the things a model is good at - which is what
 * makes a weak or slow provider look much better than it is.
 *
 * Rules, not a model, and it runs on the normalised text RulesBrain uses
 * (ة -> ه, ى -> ي), so a pattern written here matches what the recogniser gives.
 */
public final class Router {

    public enum Kind {
        /** A command for the phone: alarms, apps, calls, messages. */
        ACTION,
        /** "فكرك إن..." - a fact to keep. */
        REMEMBER,
        /** "فاكرة إيه عني" - a fact to recall. */
        RECALL,
        /** Her name, her slogan, who made her, what she can do. */
        SELF,
        /** The clock or the date: answer locally, exactly. */
        TIME,
        /** A real question, or a real remark: the model earns its keep here. */
        QUESTION
    }

    private Router() {
    }

    public static Kind classify(String normalized) {
        String t = normalized == null ? "" : normalized;
        if (t.isEmpty()) return Kind.QUESTION;

        if (t.matches(".*(فكرك|افتكر|خلي بالك|متنسيش|سجلي|احفظي).*")) return Kind.REMEMBER;
        if (t.matches(".*(فاكره ايه|فاكرة ايه|بتفتكري ايه|انت عارفه عني|تعرفي عني ايه|"
                + "قوليلي اللي فاكره).*")) return Kind.RECALL;

        if (t.matches(".*(منبه|نبهيني|فكريني|ذكريني|منبها|مؤقت|عداد).*")) return Kind.ACTION;
        if (t.matches(".*(افتحي|شغلي|قفلي|اتصلي|كلمي|ابعتي|ابعت|صوري|صور|اضربي|نوري).*")) {
            return Kind.ACTION;
        }

        if (t.matches(".*(الساعه|الوقت|التاريخ|النهارده كام|انهارده كام).*")) return Kind.TIME;

        if (t.matches(".*(مش كل اللي بيتكلم بيفهم).*")) return Kind.SELF;
        if (t.matches(".*(اسمك ايه|انتي مين|مين انتي|مين عملك|مين طورك|مين مطورك|"
                + "بتعملي ايه|امكانياتك|تعرفي تعملي ايه|هيبقي ليكي جسم|بتشوفي).*")) {
            return Kind.SELF;
        }
        if (t.matches(".*(ازيك|عامله ايه|اخبارك|صباح الخير|مساء الخير|اهلا|سلام).*")) {
            return Kind.SELF;
        }
        return Kind.QUESTION;
    }

    /** True when a model call can help. The rest is answered on the phone. */
    public static boolean needsModel(String normalized) {
        return classify(normalized) == Kind.QUESTION;
    }
}
