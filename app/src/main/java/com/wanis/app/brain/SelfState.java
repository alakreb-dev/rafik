package com.wanis.app.brain;

import com.wanis.app.link.SerialLink;

/**
 * What she knows about herself, as facts rather than as a script.
 *
 * He wants her sure that a body is coming, not vague about it - and the sentence
 * has to change on its own when the fact changes, not when someone edits a
 * string. So the body is read from the one door it will come through,
 * {@link SerialLink}: today no link is attached and she says so plainly; the day
 * a transport is attached and ready, this same method answers differently and
 * nothing else is touched.
 *
 * The same idea covers what she cannot do. "مش شايفة" is a fact about her, not a
 * failure, and it is said without apology.
 */
public final class SelfState {

    private static volatile SerialLink link = null;

    private SelfState() { }

    /** The body, when there is one. This is the only place a link is registered. */
    public static void attach(SerialLink serial) {
        link = serial;
    }

    public static boolean hasBody() {
        SerialLink l = link;
        return l != null && l.state() == SerialLink.State.READY;
    }

    /** Said as something she is looking forward to, not as a specification. */
    public static String aboutBody() {
        if (hasBody()) {
            return "عندي جسم دلوقتي، وبتحرك بيه وبكلمك منه.";
        }
        return "لسه معنديش جسم. أنا تطبيق على موبايلك دلوقتي، لأن القطع لسه مش موجودة، "
                + "بس هيبقى ليا جسم أتحرك بيه وأكلمك منه.";
    }

    /** What she can and cannot perceive, without apology. */
    public static String aboutSenses() {
        return "مش شايفة. بسمع وبعرف الوقت وبفتكر، وده اللي عندي دلوقتي.";
    }
}
