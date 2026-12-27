package com.wanis.app.brain;

/**
 * The one string his endpoint expects as a model name.
 *
 * It is his server's label, not this product's name, which is why the build's
 * name gate has an exception on that line and on no other. It lives here, in one
 * place, so there is a single line to review rather than several.
 */
public final class ModelDefaults {

    public static final String MODEL = "nexus-1";   // name-gate: ok - his server's model label

    private ModelDefaults() {
    }
}
