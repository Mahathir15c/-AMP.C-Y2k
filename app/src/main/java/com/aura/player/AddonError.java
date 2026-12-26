package com.aura.player;

/** 13.6: one error type for the whole add-on host, so the screen can say what kind of problem it is. */
final class AddonError extends Exception {
    enum Kind {NETWORK, AUTH, RATE, NOT_FOUND, PROTOCOL, INCOMPATIBLE, PERMISSION, UNSUPPORTED}

    final Kind kind;

    AddonError(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }
}
