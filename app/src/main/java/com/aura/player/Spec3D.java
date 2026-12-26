package com.aura.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES30;
import android.opengl.Matrix;
import android.os.PowerManager;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * OG67 Spectrum 3D: a real-time waterfall of the audio being played (Engine.snap, the same tap the visualizer uses).
 * X = frequency (log), Y (depth) = time, Z (height) = amplitude. The UI thread only copies samples; FFT and OpenGL ES 3 run on their own thread.
 */
final class Spec3D {
    private Spec3D() {
    }

    static boolean active;   // Spectrum page sub tab: false = Spectrum, true = Spectrum 3D
    static int quality = 1;
    private static final int[] FFT = {2048, 4096, 8192, 16384};
    private static final int[] COLS = {96, 160, 256, 384};
    private static final int[] ROWS = {48, 90, 140, 200};
    private static final int[] FPS = {30, 30, 60, 60};
    static float yaw = -18f, pitch = 34f, dist = 3.1f;

    static void render(final LinearLayout res) {
        final View3D v = new View3D(Main.I);
        Scr.section(res, "SPECTRUM 3D (live)",
            Y.seg(new String[]{"Low", "Balanced", "High", "Ultra"}, quality, new Y.IntCb() {
                @Override
                public void on(int i) {
                    quality = i;
                    Main.I.sp.edit().putInt("s3q", i).apply();
                    v.restart();
                }
            }),
            Lab.pad(v),
            Lab.buttons(Y.btn("Reset view", new View.OnClickListener() {
                @Override
                public void onClick(View x) {
                    yaw = -18f;
                    pitch = 34f;
                    dist = 3.1f;
                    v.labels.invalidate();
                }
            })),
            Lab.note("Frequency runs left to right, time runs away from you, height is level (-90 to 0 dBFS). Drag to rotate, pinch to zoom. Higher quality uses more battery; it steps down by itself when the phone runs hot."));
    }

    static final class View3D extends FrameLayout implements TextureView.SurfaceTextureListener, Choreographer.FrameCallback {
        final TextureView tex;
        final View labels;
        final ScaleGestureDetector pinch;
        private Gl gl;
        private boolean attached;
        private long last;
        private float lx, ly;
        private float[] pcm = new float[FFT[1]];
        private String status = "Play a track to see it here";

        View3D(Context c) {
            super(c);
            quality = Math.max(0, Math.min(3, Main.I.sp.getInt("s3q", quality)));
            tex = new TextureView(c);
            tex.setOpaque(true);
            tex.setSurfaceTextureListener(this);
            addView(tex, new LayoutParams(-1, -1));
            labels = new View(c) {
                final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                final float[] m = new float[16], v = new float[4], o = new float[4];

                @Override
                protected void onDraw(Canvas cv) {
                    p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
                    p.setTextSize(com.aura.player.Y.dp(10f));
                    Th.onText(p, com.aura.player.Y.LF);
                    p.setTextAlign(Paint.Align.CENTER);
                    matrix(m, getWidth() / (float) Math.max(1, getHeight()));
                    double ny = Math.max(8000, Engine.I == null ? 44100 : Engine.I.rate()) / 2.0;
                    for (int f : new int[]{50, 200, 1000, 5000, 20000}) {
                        if (f <= ny) {
                            float x = (float) (Math.log(f / 20.0) / Math.log(ny / 20.0)) * 2 - 1;
                            at(cv, x, 0, 1.13f, f >= 1000 ? f / 1000 + "k" : String.valueOf(f));
                        }
                    }
                    at(cv, -1.14f, 0, -1f, "past");
                    at(cv, -1.14f, 0, 1f, "now");
                    at(cv, 1.16f, 0.7f, 1f, "0 dB");
                    cv.drawText(status, getWidth() / 2f, com.aura.player.Y.dp(16f), p);
                }

                private void at(Canvas cv, float x, float y, float z, String s) {
                    v[0] = x;
                    v[1] = y;
                    v[2] = z;
                    v[3] = 1;
                    Matrix.multiplyMV(o, 0, m, 0, v, 0);
                    if (o[3] > 0) {
                        cv.drawText(s, (o[0] / o[3] + 1) * getWidth() / 2, (1 - o[1] / o[3]) * getHeight() / 2, p);
                    }
                }
            };
            addView(labels, new LayoutParams(-1, -1));
            pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector d) {
                    dist = Math.max(2.0f, Math.min(6f, dist / d.getScaleFactor()));
                    labels.invalidate();
                    return true;
                }
            });
            // Rounded corners like the other LCD panels.
            setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View view, android.graphics.Outline out) {
                    out.setRoundRect(0, 0, view.getWidth(), view.getHeight(), com.aura.player.Y.dp(Th.pix() ? 0 : 8f));
                }
            });
            setClipToOutline(true);
        }

        @Override
        protected void onMeasure(int w, int h) {
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(com.aura.player.Y.dp(320f), MeasureSpec.EXACTLY));
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            return true;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            getParent().requestDisallowInterceptTouchEvent(true);
            pinch.onTouchEvent(e);
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE && e.getPointerCount() == 1 && !pinch.isInProgress()) {
                yaw = Math.max(-75f, Math.min(75f, yaw + (e.getX() - lx) * 0.25f));
                pitch = Math.max(8f, Math.min(80f, pitch + (e.getY() - ly) * 0.2f));
                labels.invalidate();
            }
            lx = e.getX();
            ly = e.getY();
            return true;
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            attached = true;
            Choreographer.getInstance().postFrameCallback(this);
        }

        @Override
        protected void onDetachedFromWindow() {
            attached = false;
            Choreographer.getInstance().removeFrameCallback(this);
            super.onDetachedFromWindow();
        }

        /** UI thread: take the newest samples at the quality's frame rate and hand them to the GL thread. */
        @Override
        public void doFrame(long now) {
            if (!attached) {
                return;
            }
            Choreographer.getInstance().postFrameCallback(this);
            Gl g = gl;
            if (g == null || !isShown() || getWindowVisibility() != VISIBLE || !getGlobalVisibleRect(new android.graphics.Rect())) {
                return;
            }
            int fps = FPS[g.q];
            PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_MODERATE) {
                fps = 24;
            }
            if (now - last < 1_000_000_000L / fps - 3_000_000L) {
                return;
            }
            last = now;
            Engine e = Engine.I;
            boolean got = e != null && e.snap(pcm);
            String s = got ? "" : StreamPlayer.active() ? "Live 3D is available for local playback" : "Paused - play a track to see it here";
            if (!s.equals(status)) {
                status = s;
                labels.invalidate();
            }
            g.push(got ? pcm : null, got ? e.rate() : 0);
        }

        void restart() {
            if (tex.isAvailable()) {
                stop();
                start(tex.getSurfaceTexture(), tex.getWidth(), tex.getHeight());
            }
        }

        private void start(SurfaceTexture st, int w, int h) {
            pcm = new float[FFT[quality]];
            gl = new Gl(st, w, h, quality);
            gl.start();
        }

        private void stop() {
            Gl g = gl;
            gl = null;
            if (g != null) {
                g.quit();
                try {
                    g.join(700);   // the next renderer can only connect once this one has released the surface
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        @Override
        public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
            start(st, w, h);
        }

        @Override
        public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
            restart();
        }

        @Override
        public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
            stop();
            return true;
        }

        @Override
        public void onSurfaceTextureUpdated(SurfaceTexture st) {
        }
    }

    static void matrix(float[] out, float aspect) {
        float[] p = new float[16], v = new float[16];
        Matrix.perspectiveM(p, 0, aspect < 1.2f ? 46f : 38f, aspect, 0.1f, 20f);
        Matrix.setLookAtM(v, 0, 0, 0, dist, 0, 0, 0, 0, 1, 0);
        Matrix.translateM(v, 0, 0, -0.1f, 0);
        Matrix.rotateM(v, 0, pitch, 1, 0, 0);
        Matrix.rotateM(v, 0, yaw, 0, 1, 0);
        Matrix.multiplyMM(out, 0, p, 0, v, 0);
    }

    private static final String VS = "#version 300 es\n"
        + "precision highp float; precision highp sampler2D;\n"
        + "layout(location=0) in vec2 g; uniform mat4 m; uniform sampler2D h; uniform float head, rows; out float a; out float age;\n"
        + "void main(){ int c=int(g.x*float(textureSize(h,0).x-1)+0.5); int n=int(rows);\n"
        + " int back=int((1.0-g.y)*(rows-1.0)+0.5); int r=(int(head)-back+n*2)%n; a=texelFetch(h,ivec2(c,r),0).r; age=1.0-g.y;\n"
        + ""
        + " gl_Position=m*vec4(g.x*2.0-1.0, a*0.75, g.y*2.0-1.0, 1.0); }";
    private static final String FS = "#version 300 es\n"
        + "precision mediump float; in float a; in float age; uniform vec3 c0,c1,c2,c3,bg; uniform float wire; out vec4 o;\n"
        + "void main(){ vec3 c = a<0.4 ? mix(c0,c1,a/0.4) : a<0.7 ? mix(c1,c2,(a-0.4)/0.3) : mix(c2,c3,clamp((a-0.7)/0.3,0.0,1.0));\n"
        + " if(wire<0.5) c=mix(bg,c,0.45); o=vec4(mix(c,bg,age*0.55),1.0); }";

    /** Owns the EGL context. Waits for samples, adds one row per push, draws. */
    static final class Gl extends Thread {
        final int q, cols, rows;
        private final SurfaceTexture st;
        private final int w, h;
        private final float[] colors = new float[15];
        private float[] pending;
        private int rate;
        private boolean dirty, done;

        Gl(SurfaceTexture st, int w, int h, int q) {
            super("spec3d");
            this.st = st;
            this.w = w;
            this.h = h;
            this.q = q;
            cols = COLS[q];
            rows = ROWS[q];
            // Theme colours are read on the UI thread: background, then a quiet-to-loud ramp.
            int bg = Th.m(com.aura.player.Y.LB);
            int[] c = {bg, Contrast.readable(Th.m(Y.G3), bg, 1.9f), Contrast.readable(Th.m(Y.GD), bg, 3.0f),
                Contrast.readable(Th.m(com.aura.player.Y.LF), bg, 5.0f), Contrast.readable(Th.m(Y.WARN), bg, 4.0f)};
            for (int i = 0; i < 5; i++) {
                colors[i * 3] = ((c[i] >> 16) & 255) / 255f;
                colors[i * 3 + 1] = ((c[i] >> 8) & 255) / 255f;
                colors[i * 3 + 2] = (c[i] & 255) / 255f;
            }
        }

        synchronized void push(float[] pcm, int r) {
            if (pcm != null) {
                pending = pcm.clone();
                rate = r;
            }
            dirty = true;
            notifyAll();
        }

        synchronized void quit() {
            done = true;
            notifyAll();
        }

        @Override
        public void run() {
            EGLDisplay d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            EGLSurface s = EGL14.EGL_NO_SURFACE;
            EGLContext ctx = EGL14.EGL_NO_CONTEXT;
            try {
                int[] ver = new int[2];
                EGL14.eglInitialize(d, ver, 0, ver, 1);
                EGLConfig[] cfg = new EGLConfig[1];
                int[] n = new int[1];
                int[] attr = {EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_NONE};
                EGL14.eglChooseConfig(d, attr, 0, cfg, 0, 1, n, 0);
                ctx = EGL14.eglCreateContext(d, cfg[0], EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE}, 0);
                s = EGL14.eglCreateWindowSurface(d, cfg[0], st, new int[]{EGL14.EGL_NONE}, 0);
                if (!EGL14.eglMakeCurrent(d, s, s, ctx)) {
                    return;
                }
                draw(d, s);
            } catch (Throwable t) {
                android.util.Log.e("AMPC", "Spectrum 3D renderer stopped", t);
            } finally {
                EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                if (s != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(d, s);
                }
                if (ctx != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglDestroyContext(d, ctx);
                }
            }
        }

        private void draw(EGLDisplay d, EGLSurface s) throws InterruptedException {
            int prog = GLES30.glCreateProgram();
            GLES30.glAttachShader(prog, shader(GLES30.GL_VERTEX_SHADER, VS));
            GLES30.glAttachShader(prog, shader(GLES30.GL_FRAGMENT_SHADER, FS));
            GLES30.glLinkProgram(prog);
            GLES30.glUseProgram(prog);
            FloatBuffer grid = ByteBuffer.allocateDirect(cols * rows * 8).order(ByteOrder.nativeOrder()).asFloatBuffer();
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < cols; c++) {
                    grid.put(c / (float) (cols - 1)).put(r / (float) (rows - 1));
                }
            }
            grid.position(0);
            IntBuffer tri = ByteBuffer.allocateDirect((cols - 1) * (rows - 1) * 24).order(ByteOrder.nativeOrder()).asIntBuffer();
            for (int r = 0; r < rows - 1; r++) {
                for (int c = 0; c < cols - 1; c++) {
                    int a = r * cols + c;
                    tri.put(a).put(a + 1).put(a + cols).put(a + 1).put(a + cols + 1).put(a + cols);
                }
            }
            tri.position(0);
            IntBuffer lines = ByteBuffer.allocateDirect((cols - 1) * rows * 8).order(ByteOrder.nativeOrder()).asIntBuffer();
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < cols - 1; c++) {
                    lines.put(r * cols + c).put(r * cols + c + 1);
                }
            }
            lines.position(0);
            int[] buf = new int[3], tx = new int[1];
            GLES30.glGenBuffers(3, buf, 0);
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buf[0]);
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, grid.capacity() * 4, grid, GLES30.GL_STATIC_DRAW);
            GLES30.glEnableVertexAttribArray(0);
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0);
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buf[1]);
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, tri.capacity() * 4, tri, GLES30.GL_STATIC_DRAW);
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buf[2]);
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, lines.capacity() * 4, lines, GLES30.GL_STATIC_DRAW);
            GLES30.glGenTextures(1, tx, 0);
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tx[0]);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST);
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1);
            ByteBuffer zero = ByteBuffer.allocateDirect(cols * rows);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, cols, rows, 0, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, zero);
            ByteBuffer line = ByteBuffer.allocateDirect(cols);
            S3Math fft = new S3Math(FFT[q]);
            float[] row = new float[cols], m = new float[16];
            int head = 0;
            String[] names = {"c0", "c1", "c2", "c3"};
            for (int i = 0; i < 4; i++) {
                GLES30.glUniform3fv(GLES30.glGetUniformLocation(prog, names[i]), 1, colors, (i + 1) * 3);
            }
            GLES30.glUniform3fv(GLES30.glGetUniformLocation(prog, "bg"), 1, colors, 0);
            GLES30.glUniform1f(GLES30.glGetUniformLocation(prog, "rows"), rows);
            int um = GLES30.glGetUniformLocation(prog, "m"), uh = GLES30.glGetUniformLocation(prog, "head"),
                ul = GLES30.glGetUniformLocation(prog, "wire");
            GLES30.glViewport(0, 0, w, h);
            GLES30.glEnable(GLES30.GL_DEPTH_TEST);
            GLES30.glClearColor(colors[0], colors[1], colors[2], 1);
            while (true) {
                float[] pcm;
                int r;
                synchronized (this) {
                    while (!dirty && !done) {
                        wait();
                    }
                    if (done) {
                        return;
                    }
                    dirty = false;
                    pcm = pending;
                    pending = null;
                    r = rate;
                }
                if (pcm != null) {
                    fft.row(pcm, r, row, -90f);
                    head = (head + 1) % rows;
                    for (int c = 0; c < cols; c++) {
                        line.put(c, (byte) (row[c] * 255f + 0.5f));
                    }
                    GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, head, cols, 1, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, line);
                }
                matrix(m, w / (float) Math.max(1, h));
                GLES30.glUniformMatrix4fv(um, 1, false, m, 0);
                GLES30.glUniform1f(uh, head);
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT | GLES30.GL_DEPTH_BUFFER_BIT);
                GLES30.glUniform1f(ul, 0);
                GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL);
                GLES30.glPolygonOffset(1, 1);
                GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buf[1]);
                GLES30.glDrawElements(GLES30.GL_TRIANGLES, tri.capacity(), GLES30.GL_UNSIGNED_INT, 0);
                GLES30.glUniform1f(ul, 1);
                GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buf[2]);
                GLES30.glDrawElements(GLES30.GL_LINES, lines.capacity(), GLES30.GL_UNSIGNED_INT, 0);
                if (!EGL14.eglSwapBuffers(d, s)) {
                    return;
                }
            }
        }

        private static int shader(int type, String src) {
            int s = GLES30.glCreateShader(type);
            GLES30.glShaderSource(s, src);
            GLES30.glCompileShader(s);
            int[] ok = new int[1];
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) {
                throw new IllegalStateException("shader: " + GLES30.glGetShaderInfoLog(s));
            }
            return s;
        }
    }
}
