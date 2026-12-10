package com.aura.player;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;

/** Offline audio analysis DSP (FFT, K-weighted loudness, true peak, band energy, fidelity classification) used by the Analysis screen. Not part of live playback. */
public class Dsp {
    public static final int H = 512;
    public static final int N = 4096;
    public static final int W = 900;
    public static final String[] BAND = {"Sub-bass", "Bass", "Low mids", "Midrange", "Upper mids", "Presence", "Treble", "Air"};
    public static final double[][] BR = {new double[]{20.0d, 60.0d}, new double[]{60.0d, 250.0d}, new double[]{250.0d, 500.0d}, new double[]{500.0d, 2000.0d}, new double[]{2000.0d, 4000.0d}, new double[]{4000.0d, 6000.0d}, new double[]{6000.0d, 12000.0d}, new double[]{12000.0d, 20000.0d}};
    public static final double[] BREF = {2.0d, 10.0d, 5.0d, 0.0d, -6.0d, -11.0d, -20.0d, -32.0d};
    static final double[][] TPC = (double[][]) Array.newInstance((Class<?>) Double.TYPE, 3, 16);

    /** All numbers produced by one analysis run. */
    public static class Result {
        public double[] avgDb;
        public double blockCrest;
        public int blocks;
        public float ceilP10;
        public float ceilP90;
        public int checks;
        public long clip;
        public int cls;
        public String clsName;
        public double crest;
        public float cutoff;
        public double dr;
        public float drop;
        public int effBits;
        public long frames;
        public boolean gridBroken;
        public int holes;
        public double imbal;
        public long jumps;
        public double lra;
        public double monoLoss;
        public int negBlocks;
        public float ny;
        public double[] pkDb;
        public double plr;
        public int[] px;
        public long runs;
        public int silentBlocks;
        public double spectralFloor;
        public int triggered;
        public double widthDb;
        public double integ = -200.0d;
        public double shortMax = -200.0d;
        public double momMax = -200.0d;
        public double tp = -200.0d;
        public double samplePk = -200.0d;
        public double rms = -200.0d;
        public double noiseFloor = -200.0d;
        public double dcL = -200.0d;
        public double dcR = -200.0d;
        public double corr = 1.0d;
        public double[] bandDb = new double[8];
        public double[] bandRel = new double[8];
        public ArrayList<String> okEv = new ArrayList<>();
        public ArrayList<String> badEv = new ArrayList<>();
    }

    /** Builds the three 16-tap windowed-sinc fractional-delay tables (offsets 1/4, 2/4, 3/4) used by true-peak interpolation. */
    static {
        for (int i2 = 1; i2 <= 3; i2++) {
            for (int i4 = 0; i4 < 16; i4++) {
                double d = (i4 - 7) - (i2 / 4.0d);
                TPC[i2 - 1][i4] = (Math.abs(d) < 1.0E-9d ? 1.0d : Math.sin(3.141592653589793d * d) / (3.141592653589793d * d)) * (Math.abs(d) < 8.0d ? (Math.cos((d * 3.141592653589793d) / 8.0d) + 1.0d) * 0.5d : 0.0d);
            }
        }
    }

    /** In-place radix-2 FFT on separate real/imaginary arrays. */
    public static void fft(float[] fArr, float[] fArr2) {
        int length = fArr.length;
        int i = 0;
        for (int i2 = 1; i2 < length; i2++) {
            int i3 = length >> 1;
            while ((i & i3) != 0) {
                i ^= i3;
                i3 >>= 1;
            }
            i ^= i3;
            if (i2 < i) {
                float f = fArr[i2];
                fArr[i2] = fArr[i];
                fArr[i] = f;
                float f2 = fArr2[i2];
                fArr2[i2] = fArr2[i];
                fArr2[i] = f2;
            }
        }
        for (int i4 = 2; i4 <= length; i4 <<= 1) {
            double d = (-6.283185307179586d) / i4;
            float cos = (float) Math.cos(d);
            float sin = (float) Math.sin(d);
            for (int i5 = 0; i5 < length; i5 += i4) {
                float f3 = 1.0f;
                float f4 = 0.0f;
                int i6 = 0;
                while (i6 < i4 / 2) {
                    int i7 = i5 + i6;
                    int i8 = (i4 / 2) + i7;
                    float f5 = (fArr[i8] * f3) - (fArr2[i8] * f4);
                    float f6 = (fArr[i8] * f4) + (fArr2[i8] * f3);
                    fArr[i8] = fArr[i7] - f5;
                    fArr2[i8] = fArr2[i7] - f6;
                    fArr[i7] = fArr[i7] + f5;
                    fArr2[i7] = fArr2[i7] + f6;
                    float f7 = (f3 * cos) - (f4 * sin);
                    f4 = (f4 * cos) + (f3 * sin);
                    i6++;
                    f3 = f7;
                }
            }
        }
    }

    /** Small delay line used by the true-peak interpolator. */
    static class DL {
        double[] a = new double[1024];
        int n;

        DL() {
        }

        void add(double d) {
            if (this.n == this.a.length) {
                this.a = Arrays.copyOf(this.a, this.n * 2);
            }
            double[] dArr = this.a;
            int i = this.n;
            this.n = i + 1;
            dArr[i] = d;
        }

        double[] arr() {
            return Arrays.copyOf(this.a, this.n);
        }
    }

    /** Converts mean-square energy to LUFS. */
    static double lufs(double d) {
        if (d <= 1.0E-20d) {
            return -200.0d;
        }
        return (-0.691d) + (10.0d * Math.log10(d));
    }

    /** Linear amplitude to decibels. */
    static double db(double d) {
        return 20.0d * Math.log10(Math.max(d, 1.0E-10d));
    }

    /** K-weighting filter coefficients for a given sample rate. */
    static double[][] kw(double d) {
        double tan = Math.tan((1681.974450955533d * 3.141592653589793d) / d);
        double pow = Math.pow(10.0d, 3.999843853973347d / 20.0d);
        double pow2 = Math.pow(pow, 0.4996667741545416d);
        double d2 = 1.0d + (tan / 0.7071752369554196d) + (tan * tan);
        double[] dArr = {((((pow2 * tan) / 0.7071752369554196d) + pow) + (tan * tan)) / d2, (2.0d * ((tan * tan) - pow)) / d2, ((pow - ((pow2 * tan) / 0.7071752369554196d)) + (tan * tan)) / d2};
        double[] dArr2 = {1.0d, (2.0d * ((tan * tan) - 1.0d)) / d2, ((tan * tan) + (1.0d - (tan / 0.7071752369554196d))) / d2};
        double tan2 = Math.tan((38.13547087602444d * 3.141592653589793d) / d);
        double d3 = 1.0d + (tan2 / 0.5003270373238773d) + (tan2 * tan2);
        return new double[][]{dArr, dArr2, new double[]{1.0d, -2.0d, 1.0d}, new double[]{1.0d, (2.0d * ((tan2 * tan2) - 1.0d)) / d3, ((tan2 * tan2) + (1.0d - (tan2 / 0.5003270373238773d))) / d3}};
    }

    /** Streaming accumulator: feed PCM blocks, then read loudness, peaks, spectrum, band energies and bit-depth evidence. */
    public static class Acc {
        double bL;
        double bLR;
        double bPk;
        double bR;
        public final int blk;
        int bn;
        public final int ch;
        long clip;
        double dcL;
        double dcR;
        final long every;
        long fi;
        int filled;
        boolean gridBroken;
        long hp;
        final boolean img;
        long jumps;
        final double[][] k;
        long n;
        long orBits;
        double pk;
        double prevL;
        int[] px;
        public final int rate;
        double rawS;
        int runL;
        int runR;
        long runs;
        double sL;
        double sLR;
        double sM;
        double sR;
        double sS;
        int sn;
        double ssA;
        double ssB;
        public final int sub;
        final long total;
        double tp;
        double winSq;
        int wk;
        public double tol = 8.0d;
        final double[][] st = (double[][]) Array.newInstance((Class<?>) Double.TYPE, 2, 4);
        final DL ms = new DL();
        final DL qr = new DL();
        final DL blkRms = new DL();
        final DL blkPk = new DL();
        final DL blkCorr = new DL();
        final DL blkCrest = new DL();
        final float[][] hist = (float[][]) Array.newInstance((Class<?>) Float.TYPE, 2, 16);
        final float[] win = new float[Dsp.N];
        final float[] re = new float[Dsp.N];
        final float[] im = new float[Dsp.N];
        final float[] hann = new float[Dsp.N];
        final double[] avgPow = new double[2048];
        final double[] pkPow = new double[2048];
        final DL ceil = new DL();
        /** 10.9: whole-file analyzers that share this decode (advanced spectrum and integrity check). */
        final Adv adv;
        final Integ.FileCheck chk;

        public Acc(int i, int i2, long j, boolean z) {
            this.rate = i;
            this.ch = Math.max(1, i2);
            this.total = j;
            this.img = z;
            this.sub = Math.max(1, i / 10);
            this.blk = i * 3;
            this.k = Dsp.kw(i);
            this.every = Math.max(4096L, (j - 4096) / 900);
            this.adv = new Adv(i, i2, j);
            this.chk = new Integ.FileCheck(i, i2);
            Adv.cur = this.adv;
            for (int i3 = 0; i3 < 4096; i3++) {
                this.hann[i3] = (float) (0.5d - (Math.cos((6.283185307179586d * i3) / 4095.0d) * 0.5d));
            }
            if (z) {
                this.px = new int[460800];
                Arrays.fill(this.px, -16777216);
            }
        }

        double kwf(int i, double d) {
            double[] dArr = this.st[i];
            double d2 = (this.k[0][0] * d) + dArr[0];
            dArr[0] = ((this.k[0][1] * d) - (this.k[1][1] * d2)) + dArr[1];
            dArr[1] = (this.k[0][2] * d) - (this.k[1][2] * d2);
            double d3 = (this.k[2][0] * d2) + dArr[2];
            dArr[2] = ((this.k[2][1] * d2) - (this.k[3][1] * d3)) + dArr[3];
            dArr[3] = (d2 * this.k[2][2]) - (this.k[3][2] * d3);
            return d3;
        }

        public int windows() {
            return this.wk;
        }

        public void add(float[] fArr, int i) {
            this.adv.add(fArr, i);
            this.chk.add(fArr, i);
            int min = Math.min(this.ch, 2);
            int i2 = 0;
            while (true) {
                int i3 = i2;
                if (i3 < i) {
                    float f = fArr[this.ch * i3];
                    float f2 = min > 1 ? fArr[(this.ch * i3) + 1] : f;
                    double abs = Math.abs(f);
                    double abs2 = Math.abs(f2);
                    this.pk = Math.max(this.pk, Math.max(abs, abs2));
                    if (abs >= 0.9999d || abs2 >= 0.9999d) {
                        this.clip++;
                    }
                    if (abs >= 0.9999d) {
                        int i4 = this.runL + 1;
                        this.runL = i4;
                        if (i4 == 3) {
                            this.runs++;
                        }
                    } else {
                        this.runL = 0;
                    }
                    if (min > 1) {
                        if (abs2 >= 0.9999d) {
                            int i5 = this.runR + 1;
                            this.runR = i5;
                            if (i5 == 3) {
                                this.runs++;
                            }
                        } else {
                            this.runR = 0;
                        }
                    }
                    if (Math.abs(f - this.prevL) > 1.2d) {
                        this.jumps++;
                    }
                    this.prevL = f;
                    if (!this.gridBroken) {
                        int i6 = 0;
                        while (true) {
                            if (i6 >= min) {
                                break;
                            }
                            double d = (i6 == 0 ? f : f2) * 8388608.0d;
                            double rint = Math.rint(d);
                            if (Math.abs(d - rint) > 0.02d) {
                                this.gridBroken = true;
                                break;
                            } else {
                                this.orBits |= Math.abs((long) rint);
                                i6++;
                            }
                        }
                    }
                    this.sL += f * f;
                    this.sR += f2 * f2;
                    this.sLR += f * f2;
                    double d2 = 0.5d * (f + f2);
                    double d3 = (f - f2) * 0.5d;
                    this.sM += d2 * d2;
                    this.sS = (d3 * d3) + this.sS;
                    this.dcL += f;
                    this.dcR += f2;
                    this.n++;
                    this.bL += f * f;
                    this.bR += f2 * f2;
                    this.bLR += f * f2;
                    this.bPk = Math.max(this.bPk, Math.max(abs, abs2));
                    int i7 = this.bn + 1;
                    this.bn = i7;
                    if (i7 == this.blk) {
                        double sqrt = Math.sqrt((this.bL + this.bR) / (2.0d * this.bn));
                        this.blkRms.add(sqrt);
                        this.blkPk.add(this.bPk);
                        this.blkCrest.add(Dsp.db(this.bPk / Math.max(sqrt, 1.0E-10d)));
                        if (this.bL > 0.0d && this.bR > 0.0d) {
                            this.blkCorr.add(this.bLR / Math.sqrt(this.bL * this.bR));
                        }
                        this.bPk = 0.0d;
                        this.bLR = 0.0d;
                        this.bR = 0.0d;
                        this.bL = 0.0d;
                        this.bn = 0;
                    }
                    double kwf = kwf(0, f);
                    double kwf2 = min > 1 ? kwf(1, f2) : 0.0d;
                    this.ssA = (kwf * kwf) + this.ssA;
                    this.ssB = (kwf2 * kwf2) + this.ssB;
                    this.rawS += ((f * f) + (f2 * f2)) * 0.5d;
                    int i8 = this.sn + 1;
                    this.sn = i8;
                    if (i8 == this.sub) {
                        this.ms.add(min > 1 ? (this.ssA + this.ssB) / this.sub : this.ssA / this.sub);
                        this.qr.add(this.rawS / this.sub);
                        this.rawS = 0.0d;
                        this.ssB = 0.0d;
                        this.ssA = 0.0d;
                        this.sn = 0;
                    }
                    this.hist[0][(int) (this.hp & 15)] = f;
                    this.hist[1][(int) (this.hp & 15)] = f2;
                    this.hp++;
                    if (this.hp >= 16) {
                        for (int i9 = 0; i9 < min; i9++) {
                            float f3 = this.hist[i9][(int) ((this.hp - 9) & 15)];
                            float f4 = this.hist[i9][(int) ((this.hp - 8) & 15)];
                            this.tp = Math.max(this.tp, Math.max(Math.abs(f3), Math.abs(f4)));
                            if (Math.abs(f3) > 0.35f || Math.abs(f4) > 0.35f) {
                                for (int i11 = 0; i11 < 3; i11++) {
                                    double d4 = 0.0d;
                                    for (int i12 = 0; i12 < 16; i12++) {
                                        d4 += Dsp.TPC[i11][i12] * this.hist[i9][(int) (((this.hp - 16) + i12) & 15)];
                                    }
                                    this.tp = Math.max(this.tp, Math.abs(d4));
                                }
                            }
                        }
                    }
                    if (this.wk < 900 && this.fi >= this.wk * this.every) {
                        float[] fArr2 = this.win;
                        int i13 = this.filled;
                        this.filled = i13 + 1;
                        fArr2[i13] = (float) d2;
                        this.winSq += d2 * d2;
                        if (this.filled == 4096) {
                            spec();
                            this.filled = 0;
                            this.winSq = 0.0d;
                            this.wk++;
                        }
                    }
                    i2 = i3 + 1;
                    this.fi++;
                } else {
                    return;
                }
            }
        }

        void spec() {
            for (int i = 0; i < 4096; i++) {
                this.re[i] = this.win[i] * this.hann[i];
                this.im[i] = 0.0f;
            }
            Dsp.fft(this.re, this.im);
            float[] fArr = new float[2048];
            for (int i2 = 0; i2 < 2048; i2++) {
                double d = (this.re[i2] * this.re[i2]) + (this.im[i2] * this.im[i2]);
                double[] dArr = this.avgPow;
                dArr[i2] = dArr[i2] + d;
                if (d > this.pkPow[i2]) {
                    this.pkPow[i2] = d;
                }
                fArr[i2] = (float) (Math.log10((d / 1048576.0d) + 1.0E-15d) * 10.0d);
            }
            if (Dsp.db(Math.sqrt(this.winSq / 4096.0d)) > -50.0d) {
                int i3 = 2047;
                while (true) {
                    if (i3 <= 3) {
                        break;
                    }
                    if (fArr[i3] > -88.0f && fArr[i3 - 1] > -88.0f && fArr[i3 - 2] > -88.0f) {
                        this.ceil.add((i3 * this.rate) / 4096.0d);
                        break;
                    }
                    i3--;
                }
            }
            if (!this.img || this.wk >= 900) {
                return;
            }
            for (int i4 = 0; i4 < 512; i4++) {
                float max = Math.max(0.0f, Math.min(1.0f, (fArr[(int) (((511 - i4) / 512.0f) * 2048.0f)] + 120.0f) / 110.0f));
                this.px[(i4 * Dsp.W) + this.wk] = ((int) (Math.min(1.0f, Math.max(0.0f, ((1.0f - max) * 0.2f) + ((max * 3.0f) - 2.0f))) * 255.0f)) | (-16777216) | (((int) (Math.min(1.0f, max * 3.0f) * 255.0f)) << 16) | (((int) (Math.min(1.0f, Math.max(0.0f, (max * 3.0f) - 1.0f)) * 255.0f)) << 8);
            }
        }

        public Result finish() {
            this.adv.finish();
            Adv.last = this.adv;
            this.chk.finish();
            Integ.file = this.chk;
            int i;
            int i2;
            int i3;
            Result result = new Result();
            result.frames = this.n;
            if (this.n == 0) {
                return result;
            }
            result.px = this.px;
            result.clip = this.clip;
            result.runs = this.runs;
            result.jumps = this.jumps;
            result.gridBroken = this.gridBroken;
            result.ny = this.rate / 2.0f;
            double[] arr = this.ms.arr();
            int length = arr.length - 3;
            ArrayList arrayList = new ArrayList();
            for (int i4 = 0; i4 < length; i4++) {
                double d = (((arr[i4] + arr[i4 + 1]) + arr[i4 + 2]) + arr[i4 + 3]) / 4.0d;
                arrayList.add(Double.valueOf(d));
                result.momMax = Math.max(result.momMax, Dsp.lufs(d));
            }
            double d2 = 0.0d;
            int i5 = 0;
            Iterator it = arrayList.iterator();
            while (true) {
                i = i5;
                if (!it.hasNext()) {
                    break;
                }
                double doubleValue = ((Double) it.next()).doubleValue();
                if (Dsp.lufs(doubleValue) > -70.0d) {
                    d2 += doubleValue;
                    i5 = i + 1;
                } else {
                    i5 = i;
                }
            }
            if (i > 0) {
                double lufs = Dsp.lufs(d2 / i) - 10.0d;
                double d3 = 0.0d;
                int i6 = 0;
                Iterator it2 = arrayList.iterator();
                while (true) {
                    i3 = i6;
                    if (!it2.hasNext()) {
                        break;
                    }
                    double doubleValue2 = ((Double) it2.next()).doubleValue();
                    if (Dsp.lufs(doubleValue2) > lufs) {
                        d3 += doubleValue2;
                        i6 = i3 + 1;
                    } else {
                        i6 = i3;
                    }
                }
                if (i3 > 0) {
                    result.integ = Dsp.lufs(d3 / i3);
                }
            }
            int length2 = arr.length - 29;
            ArrayList arrayList2 = new ArrayList();
            for (int i7 = 0; i7 < length2; i7++) {
                double d4 = 0.0d;
                for (int i8 = 0; i8 < 30; i8++) {
                    d4 += arr[i7 + i8];
                }
                arrayList2.add(Double.valueOf(d4 / 30.0d));
                result.shortMax = Math.max(result.shortMax, Dsp.lufs(d4 / 30.0d));
            }
            double d5 = 0.0d;
            int i9 = 0;
            Iterator it3 = arrayList2.iterator();
            while (true) {
                i2 = i9;
                if (!it3.hasNext()) {
                    break;
                }
                double doubleValue3 = ((Double) it3.next()).doubleValue();
                if (Dsp.lufs(doubleValue3) > -70.0d) {
                    d5 += doubleValue3;
                    i9 = i2 + 1;
                } else {
                    i9 = i2;
                }
            }
            if (i2 > 1) {
                double lufs2 = Dsp.lufs(d5 / i2) - 20.0d;
                ArrayList arrayList3 = new ArrayList();
                Iterator it4 = arrayList2.iterator();
                while (it4.hasNext()) {
                    double doubleValue4 = ((Double) it4.next()).doubleValue();
                    if (Dsp.lufs(doubleValue4) > -70.0d && Dsp.lufs(doubleValue4) > lufs2) {
                        arrayList3.add(Double.valueOf(Dsp.lufs(doubleValue4)));
                    }
                }
                Collections.sort(arrayList3);
                if (arrayList3.size() > 1) {
                    result.lra = ((Double) arrayList3.get((int) (0.95d * (arrayList3.size() - 1)))).doubleValue() - ((Double) arrayList3.get((int) (0.1d * (arrayList3.size() - 1)))).doubleValue();
                }
            }
            result.samplePk = Dsp.db(this.pk);
            result.tp = Dsp.db(Math.max(this.tp, this.pk));
            result.rms = Dsp.db(Math.sqrt((this.sL + this.sR) / (2.0d * this.n)));
            result.crest = result.samplePk - result.rms;
            result.plr = result.tp - result.integ;
            result.dcL = Dsp.db(Math.abs(this.dcL / this.n));
            result.dcR = Dsp.db(Math.abs(this.dcR / this.n));
            result.imbal = 10.0d * Math.log10((this.sL + 1.0E-20d) / (this.sR + 1.0E-20d));
            result.corr = (this.sL <= 0.0d || this.sR <= 0.0d) ? 1.0d : this.sLR / Math.sqrt(this.sL * this.sR);
            result.widthDb = 10.0d * Math.log10((this.sS + 1.0E-20d) / (this.sM + 1.0E-20d));
            result.monoLoss = 10.0d * Math.log10((this.sM + 1.0E-20d) / (((this.sL + this.sR) / 2.0d) + 1.0E-20d));
            double[] arr2 = this.blkCorr.arr();
            result.blocks = arr2.length;
            for (double d6 : arr2) {
                if (d6 < 0.0d) {
                    result.negBlocks++;
                }
            }
            double[] arr3 = this.blkRms.arr();
            double[] arr4 = this.blkPk.arr();
            if (arr3.length > 0) {
                double[] dArr = (double[]) arr3.clone();
                Arrays.sort(dArr);
                int max = Math.max(1, (int) Math.ceil(dArr.length * 0.2d));
                double d7 = 0.0d;
                for (int i10 = 0; i10 < max; i10++) {
                    double d8 = dArr[(dArr.length - 1) - i10];
                    d7 += d8 * d8;
                }
                double[] dArr2 = (double[]) arr4.clone();
                Arrays.sort(dArr2);
                result.dr = Math.max(0.0d, Dsp.db(dArr2.length > 1 ? dArr2[dArr2.length - 2] : dArr2[dArr2.length - 1]) - Dsp.db(Math.sqrt(d7 / max)));
            }
            double[] arr5 = this.blkCrest.arr();
            if (arr5.length > 0) {
                double d9 = 0.0d;
                for (double d10 : arr5) {
                    d9 += d10;
                }
                result.blockCrest = d9 / arr5.length;
            }
            double[] arr6 = this.qr.arr();
            ArrayList arrayList4 = new ArrayList();
            for (double d11 : arr6) {
                if (d11 > 1.0E-12d) {
                    arrayList4.add(Double.valueOf(d11));
                } else {
                    result.silentBlocks++;
                }
            }
            if (!arrayList4.isEmpty()) {
                Collections.sort(arrayList4);
                result.noiseFloor = Math.log10(((Double) arrayList4.get((int) (0.05d * (arrayList4.size() - 1)))).doubleValue()) * 10.0d;
            }
            if (this.orBits == 0 || this.gridBroken) {
                result.effBits = this.gridBroken ? -1 : 0;
            } else {
                result.effBits = 24 - Long.numberOfTrailingZeros(this.orBits);
            }
            result.avgDb = new double[2048];
            result.pkDb = new double[2048];
            double max2 = Math.max(1, this.wk);
            for (int i11 = 0; i11 < 2048; i11++) {
                result.avgDb[i11] = 10.0d * Math.log10(((this.avgPow[i11] / max2) / 1048576.0d) + 1.0E-15d);
                result.pkDb[i11] = 10.0d * Math.log10((this.pkPow[i11] / 1048576.0d) + 1.0E-15d);
            }
            double[] dArr3 = new double[2048];
            for (int i12 = 0; i12 < 2048; i12++) {
                double d12 = 0.0d;
                int i13 = 0;
                for (int max3 = Math.max(0, i12 - 4); max3 <= Math.min(2047, i12 + 4); max3++) {
                    d12 += result.avgDb[max3];
                    i13++;
                }
                dArr3[i12] = d12 / i13;
            }
            double d13 = this.rate / 4096.0d;
            int i14 = 2047;
            while (true) {
                if (i14 <= 3) {
                    i14 = 0;
                    break;
                }
                if (dArr3[i14] > -105.0d) {
                    break;
                }
                i14--;
            }
            result.cutoff = (float) (i14 * d13);
            int max4 = Math.max(1, (int) Math.round(1000.0d / d13));
            result.drop = i14 + max4 < 2048 ? (float) (dArr3[Math.max(0, i14 - max4)] - dArr3[i14 + max4]) : 0.0f;
            result.spectralFloor = (max4 * 3) + i14 < 2048 ? dArr3[i14 + (max4 * 3)] : -150.0d;
            int i15 = 2000;
            while (i15 < result.cutoff - 1000.0f && result.holes < 5) {
                double d14 = 0.0d;
                double d15 = 0.0d;
                int i16 = 0;
                int i17 = 0;
                for (int i18 = (int) ((i15 - 500) / d13); i18 < ((int) (i15 / d13)); i18++) {
                    d14 += dArr3[i18];
                    i16++;
                }
                for (int i19 = (int) (i15 / d13); i19 < ((int) ((i15 + 300) / d13)); i19++) {
                    d15 += dArr3[i19];
                    i17++;
                }
                if (i16 > 0 && i17 > 0 && (d14 / i16) - (d15 / i17) > 18.0d) {
                    result.holes++;
                    i15 += 600;
                }
                i15 += 100;
            }
            double[] arr7 = this.ceil.arr();
            if (arr7.length > 3) {
                Arrays.sort(arr7);
                result.ceilP10 = (float) arr7[(int) (0.1d * (arr7.length - 1))];
                result.ceilP90 = (float) arr7[(int) (0.9d * (arr7.length - 1))];
            }
            int i20 = 0;
            while (true) {
                int i21 = i20;
                if (i21 >= 8) {
                    break;
                }
                int i22 = (int) (Dsp.BR[i21][0] / d13);
                int min = (int) Math.min(Dsp.BR[i21][1] / d13, 2047);
                if (min <= i22 || Dsp.BR[i21][0] >= this.rate / 2.0d) {
                    result.bandDb[i21] = Double.NaN;
                } else {
                    double d16 = 0.0d;
                    for (int i23 = i22; i23 <= min; i23++) {
                        d16 += result.avgDb[i23];
                    }
                    result.bandDb[i21] = d16 / ((min - i22) + 1);
                }
                i20 = i21 + 1;
            }
            for (int i24 = 0; i24 < 8; i24++) {
                result.bandRel[i24] = result.bandDb[i24] - result.bandDb[3];
            }
            return result;
        }
    }

    /** Classifies the file (lossless / upsampled / lossy transcode / etc.) from the accumulated evidence. */
    public static void classify(Result result, boolean z, int i, int i2, double d) {
        int i3;
        int i4;
        boolean z2;
        result.checks = 6;
        result.triggered = 0;
        float f = i2 / 2.0f;
        float f2 = result.cutoff;
        boolean z3 = f2 > f - 1500.0f;
        boolean z4 = !z3 && result.drop >= 30.0f && f >= 20000.0f;
        if (!z) {
            if (z4 && f2 < 20500.0f) {
                result.triggered++;
                i3 = (f2 < 19000.0f ? 2 : 1) + 0;
                result.badEv.add(String.format("Abrupt spectral cliff near %.1f kHz (about %.0f dB across 1 kHz).", Float.valueOf(f2 / 1000.0f), Float.valueOf(result.drop)));
            } else if (z3 || f < 20000.0f) {
                if (z3) {
                    result.okEv.add(String.format("Content reaches %.1f kHz, close to the format’s ceiling.", Float.valueOf(f2 / 1000.0f)));
                }
                i3 = 0;
            } else {
                result.okEv.add(String.format("No abrupt cliff: content reaches %.1f kHz and rolls off gradually.", Float.valueOf(f2 / 1000.0f)));
                i3 = 0;
            }
            if (z4 && result.ceilP90 > 0.0f && result.ceilP90 - result.ceilP10 < 400.0f) {
                result.triggered++;
                i3++;
                result.badEv.add("The frequency ceiling stays fixed across the track, like an encoder low-pass.");
            } else if (result.ceilP90 > 0.0f) {
                result.okEv.add(String.format("Frequency ceiling varies across the track (%.1f–%.1f kHz), as natural content does.", Float.valueOf(result.ceilP10 / 1000.0f), Float.valueOf(result.ceilP90 / 1000.0f)));
            }
            double[] dArr = {15500.0d, 16000.0d, 17000.0d, 17500.0d, 18000.0d, 19000.0d, 19500.0d, 20000.0d};
            boolean z5 = false;
            if (z4) {
                for (double d2 : dArr) {
                    if (Math.abs(f2 - d2) < 350.0d) {
                        z5 = true;
                    }
                }
            }
            if (z5) {
                result.triggered++;
                i3++;
                result.badEv.add("The cut-off sits on a frequency commonly used by lossy encoders.");
            }
            if (result.holes > 0) {
                result.triggered++;
                result.badEv.add(result.holes + " abrupt level step(s) inside the spectrum (possible encoder band-limiting).");
                i4 = i3 + 1;
            } else {
                result.okEv.add("No abrupt spectral discontinuities found.");
                i4 = i3;
            }
            if (i2 <= 48000 || f2 >= 24000.0f || f2 >= f * 0.6d) {
                z2 = false;
            } else {
                result.triggered++;
                z2 = true;
                result.badEv.add(String.format("Sample rate is %.1f kHz but content stops at %.1f kHz (possible upsampling).", Float.valueOf(i2 / 1000.0f), Float.valueOf(f2 / 1000.0f)));
            }
            if (i > 16 && result.effBits > 0 && result.effBits <= 16 && !result.gridBroken) {
                result.triggered++;
                z2 = true;
                result.badEv.add("Declared " + i + "-bit, but the low bits are never used (looks like 16-bit audio padded to a larger word length).");
            } else if (i > 16 && (result.gridBroken || result.effBits > 16)) {
                result.okEv.add("The " + i + "-bit word length carries real low-bit detail.");
            }
            if (f < 20000.0f || d < 8.0d || result.rms < -60.0d) {
                result.cls = 5;
                result.clsName = "Inconclusive";
                result.badEv.add(f < 20000.0f ? "At this sample rate the spectrum ends below 20 kHz, so an encoder low-pass cannot be judged." : "The clip is too short or too quiet for a reliable judgement.");
                return;
            } else if (z2) {
                result.cls = 3;
                result.clsName = "Suspicious upsampling characteristics";
                return;
            } else if (i4 >= 3) {
                result.cls = 4;
                result.clsName = "Strong evidence of lossy-origin characteristics";
                return;
            } else if (i4 >= 1) {
                result.cls = 2;
                result.clsName = "Possible lossy-source characteristics";
                return;
            } else {
                result.cls = 1;
                result.clsName = "No suspicious evidence detected";
                return;
            }
        }
        result.cls = 4;
        result.clsName = "Strong evidence of lossy-origin characteristics";
        result.badEv.add("The file’s own codec is lossy, so it is lossy by definition.");
        result.triggered = 1;
    }
}
