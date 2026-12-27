package com.wanis.app.memory;

import com.wanis.app.brain.BrainEngine;

import java.util.List;

/**
 * Remembering, and reading it back, in her own voice.
 *
 * Pure on purpose: the store is an interface, so this logic is checked on a
 * desktop JVM (tools/memory-check) with a fake store, the same way the phrase and
 * alarm tables are.
 *
 * The rule that matters: she only ever says what is in the store. No memory is
 * invented, and "معرفش" is a complete answer.
 */
public final class MemoryBrain {

    private final MemoryApi memory;

    public MemoryBrain(MemoryApi memory) {
        this.memory = memory;
    }

    /** Null when this is not a memory request. */
    public BrainEngine.Reply handle(String t, String original) {
        if (memory == null) return null;

        if (t.matches(".*(اسمي ايه|اسمي ايش|فاكرة اسمي).*")) {
            String name = memory.recall("name");
            return name == null
                    ? new BrainEngine.Reply("معرفش اسمك لسه. قولي: اسمي كذا.", "neutral")
                    : new BrainEngine.Reply("انت " + name + ".", "happy");
        }

        if (t.matches(".*اسمي\\s+(.+)")) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("اسمي\\s+(.+)").matcher(original);
            if (m.find()) {
                String name = m.group(1).trim();
                if (!name.isEmpty()) {
                    memory.remember("name", name, original);
                    return new BrainEngine.Reply("تشرفنا يا " + name + ". هفتكرها.", "happy");
                }
            }
        }

        if (t.matches(".*(افتكر|خلي بالك|خدي بالك|خليكي فاكره)\\s+(إن|ان)?\\s*(.+)")) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile(".*(?:افتكر|خلي بالك|خدي بالك|خليكي فاكره)\\s+(?:إن|ان)?\\s*(.+)")
                    .matcher(original);
            if (m.find()) {
                String fact = m.group(1).trim();
                if (fact.length() > 1) {
                    memory.remember("note:" + fact.hashCode(), fact, original);
                    return new BrainEngine.Reply("تمام، هفتكرها.", "happy");
                }
            }
        }

        if (t.matches(".*(فاكره ايه عني|فاكره ايه|انتي فاكره ايه|ايه اللي فاكره|قولي اللي فاكره|فاكره عني ايه).*")) {
            return recall();
        }

        if (t.matches(".*(انسي|امسحي|متفتكريش)\\s+(.+)")) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile(".*(?:انسى|انسي|امسحي|متفتكريش)\\s+(.+)").matcher(original);
            if (m.find()) {
                String what = m.group(1).trim();
                if (what.contains("اسمي") || what.contains("اسمى")) {
                    memory.forget("name");
                    return new BrainEngine.Reply("نسيت اسمك.", "neutral");
                }
                return new BrainEngine.Reply("مش لاقية حاجة بالاسم ده عندي.", "neutral");
            }
        }
        return null;
    }

    private BrainEngine.Reply recall() {
        List<MemoryApi.Entry> entries = memory.recent(3);
        if (entries.isEmpty()) {
            return new BrainEngine.Reply("لسه معنديش حاجة عنك.", "neutral");
        }
        StringBuilder sb = new StringBuilder("فاكرة");
        for (int i = 0; i < entries.size(); i++) {
            MemoryApi.Entry e = entries.get(i);
            String value = "name".equals(e.key) ? "إن اسمك " + e.value : "إن " + e.value;
            if (i == 0) sb.append(" ").append(value);
            else if (i == entries.size() - 1) sb.append("، و").append(value);
            else sb.append("، ").append(value);
        }
        sb.append(".");
        return new BrainEngine.Reply(sb.toString(), "happy");
    }
}
