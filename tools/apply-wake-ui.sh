#!/bin/sh
# Put back the wake-word screen that main approved, after a tree merge.
#
#   sh tools/apply-wake-ui.sh
#
# The robot agent's trees keep arriving with the microphone button in the corner.
# Main asked for it to go, and for a one-time question at first launch instead, and
# he approved the way back: a long press on the sensitivity chip turns the wake
# word off when it is on and asks the question again when it is off, and a "no" is
# offered once more after a week before it is final.
#
# Hand re-applying that after every merge is exactly the step that gets forgotten,
# so it is a script, and merge-tree.sh runs it.
set -e
here=$(cd "$(dirname "$0")/.." && pwd)
cd "$here"

python3 - <<'PY'
p = 'app/src/main/java/com/wanis/app/MainActivity.java'
s = open(p).read()

if 'maybeAskEnrollment' in s:
    print('wake ui: already applied')
    raise SystemExit(0)

if 'addWakeToggle(root);' not in s:
    print('wake ui: the tree has no addWakeToggle call; nothing to do', flush=True)
    raise SystemExit(0)

# 1. the button is replaced by the question, and the chip stays
s = s.replace('        addWakeToggle(root);',
              '        maybeAskEnrollment();\n        addSensitivityChip(root);', 1)

# 2. the builder itself
start = s.find('    // ------------------------------------------------------------- wake word')
end = s.find('    private void paintWakeToggle(TextView toggle, boolean on) {')
if start < 0 or end < start:
    raise SystemExit('wake ui: could not find the wake-word block')
block = '''    // ------------------------------------------------------------- wake word

    /**
     * One question, once, at first launch. He asked for the microphone button to
     * go, so this is the whole onboarding: say yes and she learns his voice now,
     * say no and she asks once more a week later before it is final.
     *
     * The question waits for the microphone permission, because a yes with no
     * permission is a promise she cannot keep - and it is marked asked when it is
     * shown, not when it is answered, so a dismissal still counts as answered.
     */
    private void maybeAskEnrollment() {
        if (wakePrefs == null || enrollment == null) return;
        if (enrollment.enrolled()) return;                 // nothing left to ask
        if (!Permissions.granted(this, Permissions.RECORD_AUDIO)) return;
        if (wakePrefs.declinedTwice()) return;             // he said no twice; that is final
        long declinedAt = wakePrefs.declinedAt();
        if (declinedAt > 0 && System.currentTimeMillis() - declinedAt < ASK_AGAIN_AFTER_MS) {
            return;                                        // the week has not passed yet
        }
        ui.postDelayed(this::askEnrollment, 1200);
    }

    /**
     * The question itself. His no is respected for a week and then offered once
     * more - not to wear him down, but because a feature he never got to see work
     * should not be lost to one tap on the first day.
     */
    private void askEnrollment() {
        if (wakePrefs == null || enrollment == null || enrollment.enrolled()) return;
        wakePrefs.setAskedOnce(true);
        dialog("كلمة التنبيه",
                "عايزني أدرب على صوتك عشان أسمعك والتطبيق مقفول؟",
                "أيوه", this::startEnrollment,
                "لأ", this::declineEnrollment);
    }

    private void declineEnrollment() {
        if (wakePrefs.declinedAt() == 0L) {
            wakePrefs.setDeclinedAt(System.currentTimeMillis());
        } else {
            wakePrefs.setDeclinedTwice(true);              // asked, and asked again
        }
    }

    /** How eagerly she listens is his call, not a constant. Three steps, one tap. */
    private void addSensitivityChip(ViewGroup root) {
        final TextView sensitivity = new TextView(this);
        sensitivity.setText("حساسية");
        sensitivity.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sensitivity.setGravity(Gravity.CENTER);
        sensitivity.setPadding(18, 10, 18, 10);
        sensitivity.setTextColor(0xCCFFFFFF);
        sensitivity.setAlpha(wakePrefs.enabled() ? 0.9f : 0.35f);
        sensitivity.setOnClickListener(v -> {
            int level = wakePrefs.nextSensitivity();
            showError(com.wanis.app.wake.KeywordMatcher.describe(level));
            if (wakePrefs.enabled()) {
                stopWakeService();
                startWakeService();
            }
        });
        // Long press: off when she is listening, and the question again when she is
        // not. Invisible on purpose, but it means neither state is a dead end - a
        // microphone with no way back is a trap, not a minimal design.
        sensitivity.setOnLongClickListener(v -> {
            if (wakePrefs.enabled()) {
                wakePrefs.setEnabled(false);
                paintWakeChip(false);
                stopWakeService();
                showError("قفلت كلمة التنبيه. دوس مطول تاني لو عايز ترجعها.");
                if (!asleep) beginHearing();
            } else {
                askEnrollment();
            }
            return true;
        });
        FrameLayout.LayoutParams chip = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        chip.setMargins(0, 0, 24, 24);
        root.addView(sensitivity, chip);
        wakeChip = sensitivity;
    }

    private void paintWakeChip(boolean on) {
        if (wakeChip == null) return;
        // Never fully hidden: this chip is also the way back to enrollment, so a
        // state with no visible control would be the trap we just removed.
        wakeChip.setAlpha(on ? 0.9f : 0.35f);
    }

'''
s = s[:start] + block + s[end:]

# 3. the old painter goes, and enrollment no longer needs a view to repaint
s = s.replace('''    private void paintWakeToggle(TextView toggle, boolean on) {
        toggle.setTextColor(on ? 0xFFFFC15E : 0x66FFFFFF);
        toggle.setAlpha(on ? 1f : 0.55f);
    }

''', '')

s = s.replace('    private void enrollVoice(final TextView toggle) {',
              '''    /** Started by the question, and by nothing else. */
    private void startEnrollment() {
        enrollVoice();
    }

    private void enrollVoice() {''')
s = s.replace('        enrollStep(prompt, toggle, samples, 0);',
              '        enrollStep(prompt, samples, 0);')
s = s.replace('''    private void enrollStep(final TextView prompt, final TextView toggle,
                            final java.util.List<short[]> samples, final int round) {''',
              '''    private void enrollStep(final TextView prompt,
                            final java.util.List<short[]> samples, final int round) {''')
s = s.replace('''                wakePrefs.setEnabled(true);
                paintWakeToggle(toggle, true);
                startWakeService();''',
              '''                wakePrefs.setEnabled(true);
                paintWakeChip(true);
                startWakeService();''')
s = s.replace('                ui.postDelayed(() -> enrollStep(prompt, toggle, samples, round + 1), 450);',
              '                ui.postDelayed(() -> enrollStep(prompt, samples, round + 1), 450);')

# 4. the field, and the week
s = s.replace('    private WakeEnrollment enrollment;',
              '    private WakeEnrollment enrollment;\n'
              '    /** The one wake control left: how eagerly she listens, and the way in and out. */\n'
              '    private TextView wakeChip;', 1)

anchor = '    private static final long SLEEP_AFTER_SILENCE_MS = 15000;'
if anchor in s and 'private static final long ASK_AGAIN_AFTER_MS' not in s:
    s = s.replace(anchor, anchor + '\n    /** One more offer a week after a no, and then never again. */\n'
                  '    private static final long ASK_AGAIN_AFTER_MS = 7L * 24 * 60 * 60 * 1000;', 1)

# 5. the question is asked again the moment the microphone permission is answered
old = '''            if (results[i] == PackageManager.PERMISSION_GRANTED) {
                Permissions.noteGranted(this, permissions[i]);
            } else {
                Permissions.noteRefusal(this, permissions[i]);
            }
        }'''
if old in s and 'maybeAskEnrollment();' not in s.split(old)[1][:200]:
    s = s.replace(old, old + '''
        // The microphone answer is in, so the one-time question can be asked now
        // instead of waiting for the next launch.
        maybeAskEnrollment();''', 1)

open(p, 'w').write(s)
print('wake ui: applied')
PY

# the preference that remembers a no, and when
python3 - <<'PY'
p = 'app/src/main/java/com/wanis/app/wake/WakePrefs.java'
s = open(p).read()
if 'declinedAt' in s:
    print('wake prefs: already applied')
    raise SystemExit(0)
anchor = '    private static final String KEY_SENSITIVITY = "sensitivity";'
if anchor not in s:
    raise SystemExit('wake prefs: no KEY_SENSITIVITY anchor')
s = s.replace(anchor, anchor + '\n    private static final String KEY_ASKED = "asked";\n'
                        '    private static final String KEY_DECLINED_AT = "declined_at";\n'
                        '    private static final String KEY_DECLINED_TWICE = "declined_twice";', 1)
anchor2 = '    public void setEnabled(boolean enabled) {'
if anchor2 not in s:
    raise SystemExit('wake prefs: no setEnabled anchor')
s = s.replace(anchor2, '''    /** The first-launch question was shown. A dismissal counts as answered. */
    public boolean askedOnce() {
        return prefs.getBoolean(KEY_ASKED, false);
    }

    public void setAskedOnce(boolean asked) {
        prefs.edit().putBoolean(KEY_ASKED, asked).apply();
    }

    /** When he said no, or 0 when he never has. */
    public long declinedAt() {
        return prefs.getLong(KEY_DECLINED_AT, 0L);
    }

    public void setDeclinedAt(long millis) {
        prefs.edit().putLong(KEY_DECLINED_AT, millis).apply();
    }

    /** A second no is final; the question does not come back after that. */
    public boolean declinedTwice() {
        return prefs.getBoolean(KEY_DECLINED_TWICE, false);
    }

    public void setDeclinedTwice(boolean twice) {
        prefs.edit().putBoolean(KEY_DECLINED_TWICE, twice).apply();
    }

''' + anchor2, 1)
open(p, 'w').write(s)
print('wake prefs: applied')
PY

# The body sentence is read through SelfState, which needs something that can
# actually attach a link. Without it R8 proves the link is always null, folds the
# answer to "no body yet" and deletes the other half - the exact failure main
# told us to check the dex for. It lives next to the UI script because both are
# ours, not the robot agent's, and a merge loses both.
python3 - <<'PY2'
p = 'app/src/main/java/com/wanis/app/link/NxbLink.java'
s = open(p).read()
if 'SelfState.attach' in s:
    print('link wiring: already applied')
    raise SystemExit(0)
if 'public boolean open()' not in s:
    print('link wiring: no open() in this tree; nothing to do')
    raise SystemExit(0)
s = s.replace('import java.io.IOException;',
              'import com.wanis.app.brain.SelfState;\n\nimport java.io.IOException;', 1)
s = s.replace("""        state = State.BUSY;          // until the body says hello
        return true;""",
              """        state = State.BUSY;          // until the body says hello
        // The body exists now, so what she says about herself has to know it. This
        // is the line that turns the answer from "no body yet" to "I have one":
        // the sentence is read from here, not written twice.
        SelfState.attach(this);
        return true;""", 1)
s = s.replace("""    public void close() {
        running = false;""",
              """    public void close() {
        running = false;
        SelfState.attach(null);      // the body is gone; she says so again""", 1)
open(p, 'w').write(s)
print('link wiring: applied')
PY2
