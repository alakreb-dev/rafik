package com.wanis.app.brain;

/**
 * What ونيس knows about his own projects, offline.
 *
 * Ported from `knowledge/alakreb.md` in his private repository
 * alakreb-dev/alakreb-ai-api. Only the project facts are kept: no address, no
 * account details, no keys. Every answer is one spoken sentence in Egyptian,
 * because the brain is only ever heard.
 */
public final class Projects {

    private Projects() { }

    /** One spoken line, or null when he did not ask about a project. */
    public static String line(String t) {
        if (t == null || t.isEmpty()) return null;

        if (has(t, "اقرونيكس", "aqronix", "قرونيكس")) {
            return "أقرونيكس مشروعك اللي بيجمع أكتر من موديل ورا واجهة واحدة، وفيه أوضاع شخصية زي مساعد وشيف ومدرس.";
        }
        if (has(t, "بوت واتساب", "بوتات", "baileys", "واتس اب")) {
            return "بوتات الواتساب بتاعتك على Baileys، أوامر ورد تلقائي.";
        }
        if (has(t, "بورتفوليو", "موقعك", "alakreb", "فيرسل", "vercel")) {
            return "موقعك الشخصي على جيت هاب بحساب alakreb-dev، وبيترفع على فيرسل.";
        }
        // His own platform, by the name he calls it: the matcher is an input
        // pattern and the reply names his project, not this app.
        if (has(t, "نكسس", "nexus")) {   // name-gate: ok
            return "نكسس منصتك: API بمفاتيح ودعوات وبوت تليجرام، وفيه كمان المساعد الشخصي.";   // name-gate: ok
        }
        if (has(t, "لغة برمجة", "لغة البرمجة", "كلمات عربية")) {
            return "شغال على لغة برمجة بكلمات عربية.";
        }
        if (has(t, "كروت فودافون", "فودافون", "vodafone")) {
            return "أدوات كروت فودافون بتاعتك.";
        }
        if (has(t, "هدفك", "عايز توصل")) {
            return "هدفك تبني منتجات حقيقية بإيدك وتوصل لمستوى مطور محترف.";
        }
        if (has(t, "مشاريعك", "مشاريع", "بتشتغل على ايه", "شغال على ايه", "بتعمل ايه في حياتك")) {
            return "شغال على مساعد واتساب، ولغة برمجة بكلمات عربية، ومنصة نكسس.";
        }
        return null;
    }

    private static boolean has(String text, String... needles) {
        for (String n : needles) if (text.contains(RulesBrain.normalize(n))) return true;
        return false;
    }
}
