package com.aura.player;

import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** OG72: AI Audio Architect screen, built only from the app's themed widgets so every skin applies to it. */
final class AiUi {
    private AiUi() {
    }

    private static final List<String[]> CHAT = new ArrayList<>();
    private static JSONObject target;        // proposal waiting for approval
    private static boolean previewing, busy, showModels;
    private static String draft = "", error = "";
    private static LinearLayout body;
    private static int animated;

    /** Back from Chrome: Android lets the focused app read the clipboard, so a copied key connects by itself. */
    private static final android.view.ViewTreeObserver.OnWindowFocusChangeListener focus = has -> {
        if (has) {
            takeCopiedKey();
        }
    };

    private static boolean waiting() {
        return System.currentTimeMillis() - AiArchitect.sp().getLong("waiting", 0) < 10 * 60000L;   // only right after Sign in
    }

    private static void takeCopiedKey() {
        if (!waiting() || busy || AiArchitect.key().length() > 0) {
            return;
        }
        android.content.ClipboardManager cb = (android.content.ClipboardManager) Main.I.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
        android.content.ClipData clip = cb == null ? null : cb.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0 || clip.getItemAt(0).getText() == null) {
            return;
        }
        String text = clip.getItemAt(0).getText().toString().trim();
        if (text.matches("(AIza[0-9A-Za-z_\\-]{30,}|AQ\\.[0-9A-Za-z_.\\-]{20,})")) {
            connect(text, true);
        }
    }

    /** Stores the key only after Google accepted it. */
    private static void connect(final String key, final boolean fromClipboard) {
        busy = true;
        error = "";
        render();
        new Thread(() -> {
            String problem = "";
            try {
                AiArchitect.refreshModels(key);
                AiArchitect.saveKey(key);
            } catch (Exception e) {
                problem = e instanceof java.io.IOException ? "No internet connection. Try again." : String.valueOf(e.getMessage());
            }
            final String p = problem;
            Main.I.h.post(() -> {
                busy = false;
                error = p;
                if (p.length() == 0) {
                    AiArchitect.sp().edit().remove("waiting").apply();
                    if (fromClipboard && android.os.Build.VERSION.SDK_INT >= 28) {
                        android.content.ClipboardManager cb = (android.content.ClipboardManager) Main.I.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                        cb.clearPrimaryClip();
                    }
                    Main.I.flash("AI CONNECTED");
                }
                render();
            });
        }, "ai-connect").start();
    }

    /** The AI tab page. */
    static View page() {
        LinearLayout col = Y.col();
        col.addView(Y.bar("AI AUDIO ARCHITECT", null, null, new View[0]));
        body = Y.col();
        body.setPadding(Y.dp(8f), 0, Y.dp(8f), Y.dp(16f));
        col.addView(Y.scroll(body), new LinearLayout.LayoutParams(-1, 0, 1f));
        col.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                v.getViewTreeObserver().addOnWindowFocusChangeListener(focus);
                v.post(() -> {
                    revert();       // an app killed during a preview gets its settings back
                    render();
                });
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                v.getViewTreeObserver().removeOnWindowFocusChangeListener(focus);
            }
        });
        render();
        return col;
    }

    /** Leaving the tab ends a preview. */
    static void leave() {
        if (previewing) {
            revert();
            render();
        }
    }

    private static View btn(String label, boolean strong, final Runnable r) {
        View.OnClickListener l = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    r.run();
                } catch (Throwable t) {
                    error = String.valueOf(t.getMessage());
                    render();
                }
            }
        };
        return strong ? Y.gbtn(label, l) : Y.btn(label, l);
    }

    private static void revert() {
        String before = AiArchitect.sp().getString("preview_before", null);
        if (before == null) {
            return;
        }
        try {
            AiArchitect.apply(new JSONObject(before));
        } catch (Exception e) {
            error = "Could not restore after preview: " + e.getMessage();
        }
        AiArchitect.sp().edit().remove("preview_before").apply();
        previewing = false;
    }

    private static void render() {
        if (body == null) {
            return;
        }
        body.removeAllViews();
        final boolean hasKey = AiArchitect.key().length() > 0;

        if (!hasKey) {
            Scr.section(body, "CONNECT", Lab.text("1. Tap the button below and sign in with your Google account in Chrome.\n"
                            + "2. Tap \"Create API key\", then \"Copy\".\n"
                            + "3. Come back to this app. It connects by itself."),
                    Lab.text(busy ? "Connecting…" : error),
                    Lab.buttons(btn("Sign in with Google (18+)", true, AiUi::openStudio), btn("Not connected? Paste the key", false, AiUi::pasteKey)),
                    Lab.note("Google requires age 18+ for its API. On the free tier Google may see and use what you send, so do not type anything private."));
        } else {
            List<View> rows = new ArrayList<>();
            rows.add(Lab.text(AiArchitect.model() + "\n" + AiArchitect.limitText(AiArchitect.model())));
            List<View> buttons = new ArrayList<>();
            buttons.add(btn(showModels ? "Close model list" : "Change model", false, () -> {
                showModels = !showModels;
                render();
            }));
            if (showModels) {
                for (final String m : AiArchitect.models()) {
                    buttons.add(btn(m + "\n" + AiArchitect.limitText(m), m.equals(AiArchitect.model()), () -> {
                        AiArchitect.sp().edit().putString("model", m).apply();
                        showModels = false;
                        render();
                    }));
                }
                buttons.add(btn("Refresh list from Google", false, AiUi::refresh));
                buttons.add(btn("Remove API key", false, () -> {
                    AiArchitect.sp().edit().remove("key").remove("iv").apply();
                    render();
                }));
            }
            rows.add(Lab.buttons(buttons.toArray(new View[0])));
            Scr.section(body, "MODEL", rows.toArray(new View[0]));
        }

        List<View> chat = new ArrayList<>();
        for (String[] c : CHAT) {
            String shown = c.length > 2 ? c[2] : c[1];
            chat.add(Lab.text(("user".equals(c[0]) ? "YOU: " : "AI: ") + shown));
        }
        if (CHAT.isEmpty()) {
            chat.add(Lab.note("Tell it your IEM / headphones, DAC, favourite artists and the sound you like. Example: make it warmer and less bright."));
        }
        if (busy) {
            chat.add(Lab.text("Thinking…"));
        }
        if (error.length() > 0) {
            chat.add(Lab.text(error + "\nThe player and your settings are not affected."));
        }
        final EditText in = new EditText(Main.I);
        in.setText(draft);
        in.setHint("Ask about your sound…");
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        Th.tc(in, Y.LF);
        Th.hc(in, -2000027798);
        Y.lcd(in, 8f);
        in.setPadding(Y.dp(12f), Y.dp(10f), Y.dp(12f), Y.dp(10f));
        in.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                draft = s.toString();
            }

            @Override
            public void afterTextChanged(android.text.Editable e) {
            }
        });
        chat.add(Lab.pad(in));
        chat.add(Lab.buttons(btn("Send", true, AiUi::send), btn("Clear chat", false, () -> {
            CHAT.clear();
            error = "";
            render();
        })));
        if (CHAT.size() > animated) {
            for (int i = animated; i < CHAT.size() && i < chat.size(); i++) {
                Mo.rise(chat.get(i), 28f, 420L);
            }
        }
        animated = CHAT.size();
        Scr.section(body, "CHAT", chat.toArray(new View[0]));

        if (target != null) {
            try {
                JSONObject now = previewing ? new JSONObject(AiArchitect.sp().getString("preview_before", "{}")) : AiArchitect.state();
                String changes = AiPlan.diff(now, target);
                Scr.section(body, previewing ? "PREVIEWING" : "PROPOSED CHANGES", Lab.text(changes.length() == 0 ? "No difference from now." : changes),
                        Lab.buttons(btn(previewing ? "Stop preview" : "Preview", false, AiUi::preview), btn("Apply", true, AiUi::keep),
                                btn("Discard", false, () -> {
                                    revert();
                                    target = null;
                                    render();
                                })));
            } catch (Exception e) {
                target = null;
            }
        }

        final JSONArray history = history();
        Scr.section(body, "MEMORY & UNDO", Lab.text("Remembered: " + AiArchitect.sp().getString("profile", "(nothing yet)")),
                Lab.buttons(btn("Edit remembered setup", false, () -> Y.input("Your audio setup and taste",
                                AiArchitect.sp().getString("profile", ""), s -> {
                                    AiArchitect.sp().edit().putString("profile", s).apply();
                                    render();
                                })),
                        btn("Forget setup", false, () -> {
                            AiArchitect.sp().edit().remove("profile").apply();
                            render();
                        }),
                        btn("Undo last AI change (" + history.length() + ")", false, AiUi::undo)));
    }

    private static void openStudio() {
        AiArchitect.sp().edit().putLong("waiting", System.currentTimeMillis()).apply();
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"));
        try {
            Main.I.startActivity(new Intent(i).setPackage("com.android.chrome"));
        } catch (Exception e) {
            Main.I.startActivity(i);
        }
    }

    private static void pasteKey() {
        Y.maskNext = true;
        Y.input("Gemini API key", "", key -> connect(key.trim(), false));
    }

    private static void refresh() {
        final String key = AiArchitect.key();
        new Thread(() -> {
            String problem = "";
            try {
                AiArchitect.refreshModels(key);
            } catch (Exception e) {
                problem = String.valueOf(e.getMessage());
            }
            final String p = problem;
            Main.I.h.post(() -> {
                error = p;
                render();
            });
        }, "ai-models").start();
    }

    private static void send() {
        final String q = draft.trim();
        if (q.length() == 0 || busy) {
            return;
        }
        revert();
        final String context;
        try {
            context = AiArchitect.context();
        } catch (Exception e) {
            error = String.valueOf(e.getMessage());
            render();
            return;
        }
        CHAT.add(new String[]{"user", q});
        draft = "";
        error = "";
        busy = true;
        render();
        final List<String[]> copy = new ArrayList<>(CHAT);
        new Thread(() -> {
            JSONObject answer = null;
            String problem = "";
            try {
                answer = AiArchitect.ask(copy, context);
            } catch (Exception e) {
                problem = e instanceof java.io.IOException ? "No connection to Gemini." : String.valueOf(e.getMessage());
            }
            final JSONObject a = answer;
            final String p = problem;
            Main.I.h.post(() -> receive(a, p));
        }, "ai-ask").start();
    }

    private static void receive(JSONObject a, String problem) {
        busy = false;
        error = problem;
        if (a == null) {
            if (!CHAT.isEmpty()) {
                draft = CHAT.remove(CHAT.size() - 1)[1];
            }
        } else {
            boolean topic = a.optBoolean("on_topic", true);
            String reply = a.optString("reply", "(no answer)");
            CHAT.add(new String[]{"model", a.toString(), reply});
            try {
                JSONObject p = topic ? a.optJSONObject("proposal") : null;
                if (p != null) {
                    revert();
                    target = AiPlan.merge(AiArchitect.state(), p);
                }
                if (topic) {
                    act(a.optJSONArray("actions"), p != null);
                }
                String fact = topic ? a.optString("remember").trim() : "";
                if (fact.length() > 0) {
                    String old = AiArchitect.sp().getString("profile", "");
                    String all = old.length() == 0 ? fact : old.contains(fact) ? old : old + "; " + fact;
                    AiArchitect.sp().edit().putString("profile", all.substring(Math.max(0, all.length() - 1500))).apply();
                }
            } catch (Exception e) {
                error = "Could not read the proposal: " + e.getMessage();
            }
        }
        if (body != null && body.isAttachedToWindow()) {
            render();
        }
    }

    /** Playback and navigation requested by the model. Unknown words are ignored. */
    private static void act(JSONArray actions, boolean hasProposal) {
        Main m = Main.I;
        for (int i = 0; actions != null && i < actions.length() && i < 3; i++) {
            String word = actions.optString(i);
            switch (word) {
                case "play": if (m.e.cur() != null) { m.e.setPaused(false); } break;
                case "pause": if (m.e.cur() != null) { m.e.setPaused(true); } break;
                case "next": if (m.e.cur() != null) { m.e.next(); } break;
                case "previous": if (m.e.cur() != null) { m.e.prev(); } break;
                default:
                    if (hasProposal) {
                        break;          // stay here so the Apply button is in view
                    }
                    switch (word) {
                        case "open:home": m.show(0); break;
                        case "open:library": m.show(1); break;
                        case "open:analyze": m.show(2); break;
                        case "open:stream": m.show(3); break;
                        case "open:dsp": m.show(4); break;
                        case "open:settings": m.show(5); break;
                        case "open:8d": m.push(Eight.screen()); break;
                        case "open:stage": m.push(Stage.screen()); break;
                        case "open:reverb": m.push(ReverbFx.screen()); break;
                        default: break;
                    }
            }
        }
    }

    private static void preview() {
        try {
            if (previewing) {
                revert();
            } else {
                AiArchitect.sp().edit().putString("preview_before", AiArchitect.state().toString()).commit();
                previewing = true;
                AiArchitect.apply(target);
            }
        } catch (Exception e) {
            error = String.valueOf(e.getMessage());
            revert();
        }
        render();
    }

    private static JSONArray history() {
        try {
            return new JSONArray(AiArchitect.sp().getString("history", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void keep() {
        try {
            revert();                                   // so "before" is what was there ahead of any preview
            JSONArray h = history();
            h.put(AiArchitect.state());
            while (h.length() > 10) {
                h.remove(0);
            }
            AiArchitect.apply(target);
            AiArchitect.sp().edit().putString("history", h.toString()).apply();
            target = null;
            Main.I.flash("APPLIED");
        } catch (Exception e) {
            error = String.valueOf(e.getMessage());
        }
        render();
    }

    private static void undo() {
        JSONArray h = history();
        if (h.length() == 0) {
            return;
        }
        try {
            revert();
            AiArchitect.apply(h.getJSONObject(h.length() - 1));
            h.remove(h.length() - 1);
            AiArchitect.sp().edit().putString("history", h.toString()).apply();
            Main.I.flash("RESTORED");
        } catch (Exception e) {
            error = String.valueOf(e.getMessage());
        }
        render();
    }
}
