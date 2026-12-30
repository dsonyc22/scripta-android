package com.scripta.app.handwriting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Scripta Handwriting Recognizer v2:
 * Direction-aware multistroke polyline sequence recognizer with:
 * - Optimal stroke-pairing permutation matching (handles any stroke order for E, H, A, T, Y, t, X, K...)
 * - Forward + reverse stroke check (handles clockwise/counter-clockwise o, c, e, s, u, l)
 * - Geometric & topological cues (straightness, closed-loop detection, aspect ratio, word-relative height/baseline)
 * - Strict LETTERS vs NUMBERS mode separation so digits never hijack letters (fixes Yo -> Y6, El -> E1).
 */
public class HandwritingRecognizer {

    public enum InputMode {
        LETTERS,
        NUMBERS,
        MIXED
    }

    public static class Candidate {
        public final char character;
        public final float score; // lower is better

        public Candidate(char character, float score) {
            this.character = character;
            this.score = score;
        }
    }

    /**
     * Vertical metrics of a character cluster relative to the surrounding word/line.
     */
    public static class VerticalContext {
        public final boolean isTall;         // reaches cap/ascender height
        public final boolean isShortLower;   // sits in lower x-height zone
        public final boolean hasDescender;   // drops clearly below baseline
        public final boolean isFirstInWord;

        public VerticalContext(boolean isTall, boolean isShortLower, boolean hasDescender, boolean isFirstInWord) {
            this.isTall = isTall;
            this.isShortLower = isShortLower;
            this.hasDescender = hasDescender;
            this.isFirstInWord = isFirstInWord;
        }
    }

    private static final int POINTS_PER_STROKE = 20;

    private static class NormStroke {
        final float[] xs;
        final float[] ys;
        final float straightness; // chord / length (1.0 = perfectly straight line)
        final boolean isLoop;     // endpoints close relative to perimeter
        final boolean isMostlyVertical;
        final boolean isMostlyHorizontal;

        NormStroke(float[] xs, float[] ys, float straightness, boolean isLoop,
                   boolean isMostlyVertical, boolean isMostlyHorizontal) {
            this.xs = xs;
            this.ys = ys;
            this.straightness = straightness;
            this.isLoop = isLoop;
            this.isMostlyVertical = isMostlyVertical;
            this.isMostlyHorizontal = isMostlyHorizontal;
        }
    }

    private static class Template {
        final char label;
        final List<NormStroke> strokes;
        final float aspect; // width / height
        final boolean isDigit;
        final boolean isPunct;

        Template(char label, float[][][] rawStrokes) {
            this.label = label;
            this.isDigit = Character.isDigit(label);
            this.isPunct = !Character.isLetterOrDigit(label);

            List<List<float[]>> list = new ArrayList<>();
            for (float[][] s : rawStrokes) {
                List<float[]> pts = new ArrayList<>(s.length);
                Collections.addAll(pts, s);
                list.add(pts);
            }
            float[] box = computeBox(list);
            float w = Math.max(1f, box[2] - box[0]);
            float h = Math.max(1f, box[3] - box[1]);
            this.aspect = w / h;
            this.strokes = normalizeStrokes(list, box);
        }
    }

    private final List<Template> templates = new ArrayList<>();

    public HandwritingRecognizer() {
        initTemplates();
    }

    public List<Candidate> recognize(
            List<List<float[]>> rawStrokes,
            InputMode mode,
            VerticalContext vctx) {

        if (rawStrokes == null || rawStrokes.isEmpty()) return Collections.emptyList();

        float[] box = computeBox(rawStrokes);
        float w = Math.max(1f, box[2] - box[0]);
        float h = Math.max(1f, box[3] - box[1]);
        float aspect = w / h;

        // Tiny dot -> period
        int totalPts = 0;
        for (List<float[]> s : rawStrokes) totalPts += s.size();
        if (rawStrokes.size() == 1 && w < 14f && h < 14f && totalPts <= 6) {
            List<Candidate> out = new ArrayList<>();
            out.add(new Candidate('.', 0.05f));
            out.add(new Candidate(',', 0.25f));
            return out;
        }
        // Flat horizontal bar -> hyphen
        if (rawStrokes.size() == 1 && aspect > 3.0f && h < 24f) {
            List<Candidate> out = new ArrayList<>();
            out.add(new Candidate('-', 0.06f));
            return out;
        }

        List<NormStroke> inputNorm = normalizeStrokes(rawStrokes, box);
        int inCount = inputNorm.size();

        // Fast-path geometric check: single nearly-straight tall vertical stroke -> 'l' or 'I' or '1'
        boolean singleStraightVertical = inCount == 1
                && inputNorm.get(0).isMostlyVertical
                && inputNorm.get(0).straightness > 0.86f
                && aspect < 0.36f;

        Map<Character, Float> bestScores = new HashMap<>();

        for (Template t : templates) {
            if (mode == InputMode.LETTERS && t.isDigit) continue;
            if (mode == InputMode.NUMBERS && !t.isDigit && t.label != '.' && t.label != ',' && t.label != '-') continue;

            int tCount = t.strokes.size();
            if (Math.abs(inCount - tCount) > 1) continue;

            float d;
            if (inCount == tCount) {
                d = bestPermutationDistance(inputNorm, t.strokes);
            } else {
                // Allow 1-stroke count mismatch via merged-sequence comparison with penalty
                d = mergedPolylineDistance(inputNorm, t.strokes) + 0.22f;
            }

            // Aspect ratio compatibility
            float ratioDiff = Math.abs((float) Math.log((aspect + 0.12f) / (t.aspect + 0.12f)));
            d += ratioDiff * 0.26f;

            // Single-stroke geometric bonuses & penalties
            if (inCount == 1 && tCount == 1) {
                NormStroke in0 = inputNorm.get(0);
                NormStroke tm0 = t.strokes.get(0);
                if (in0.isLoop != tm0.isLoop) {
                    d += 0.14f; // Strongly separates 'o' from 'c'/'u'/'v'/'l'
                }
                if (singleStraightVertical) {
                    if (t.label == 'l' || t.label == 'I' || t.label == 'i' || t.label == '1') {
                        d -= 0.18f;
                    } else {
                        d += 0.28f;
                    }
                }
            }

            // Word-relative vertical context (casing & ascenders/descenders)
            if (vctx != null && Character.isLetter(t.label)) {
                boolean isUpper = Character.isUpperCase(t.label);
                boolean isAscender = "bdfhklti".indexOf(t.label) >= 0;
                boolean isDescender = "gjpqy".indexOf(t.label) >= 0;
                boolean isXHeight = !isUpper && !isAscender && !isDescender;

                if (vctx.isShortLower) {
                    if (isXHeight) d -= 0.08f;
                    else if (isUpper) d += 0.18f;
                    else if (isAscender) d += 0.08f;
                } else if (vctx.isTall) {
                    if (vctx.isFirstInWord && isUpper) d -= 0.10f;
                    else if (!vctx.isFirstInWord && isAscender) d -= 0.09f;
                    else if (!vctx.isFirstInWord && isUpper) d += 0.10f;
                }

                if (vctx.hasDescender && isDescender) {
                    d -= 0.07f;
                }
            }

            // Prefer letters over rare punctuation when mixed
            if (t.isPunct) d += 0.14f;

            Float prev = bestScores.get(t.label);
            if (prev == null || d < prev) {
                bestScores.put(t.label, d);
            }
        }

        List<Candidate> ranked = new ArrayList<>();
        for (Map.Entry<Character, Float> e : bestScores.entrySet()) {
            ranked.add(new Candidate(e.getKey(), e.getValue()));
        }
        Collections.sort(ranked, Comparator.comparingDouble(c -> c.score));
        return ranked.subList(0, Math.min(6, ranked.size()));
    }

    public static char applyDiacritic(char base, String diacritic) {
        if (diacritic == null || diacritic.isEmpty()) return base;
        if ("TILDE".equals(diacritic)) {
            if (base == 'n' || base == 'u' || base == 'r') return 'ñ';
            if (base == 'N') return 'Ñ';
        }
        if ("ACUTE".equals(diacritic)) {
            switch (base) {
                case 'a': return 'á';
                case 'e': return 'é';
                case 'i': case 'l': return 'í';
                case 'o': return 'ó';
                case 'u': return 'ú';
                case 'A': return 'Á';
                case 'E': return 'É';
                case 'I': return 'Í';
                case 'O': return 'Ó';
                case 'U': return 'Ú';
                case 'n': return 'ñ';
                case 'N': return 'Ñ';
            }
        }
        if ("DOT".equals(diacritic)) {
            if (base == 'l' || base == 'I' || base == 'i' || base == '1') return 'i';
            if (base == 'j' || base == 'J') return 'j';
        }
        return base;
    }

    // ==================== SEQUENCE & PERMUTATION DISTANCE ====================

    private static float bestPermutationDistance(List<NormStroke> a, List<NormStroke> b) {
        int n = a.size();
        if (n == 1) {
            return strokeDistance(a.get(0), b.get(0));
        }
        if (n == 2) {
            float d01 = (strokeDistance(a.get(0), b.get(0)) + strokeDistance(a.get(1), b.get(1))) * 0.5f;
            float d10 = (strokeDistance(a.get(0), b.get(1)) + strokeDistance(a.get(1), b.get(0))) * 0.5f;
            return Math.min(d01, d10);
        }
        // For 3..4 strokes, compute pairwise cost matrix and pick optimal assignment
        float[][] cost = new float[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                cost[i][j] = strokeDistance(a.get(i), b.get(j));
            }
        }
        int[] perm = new int[n];
        for (int i = 0; i < n; i++) perm[i] = i;
        float[] best = {Float.MAX_VALUE};
        permuteAssign(cost, perm, 0, best);
        return best[0] / n;
    }

    private static void permuteAssign(float[][] cost, int[] perm, int idx, float[] best) {
        int n = perm.length;
        if (idx == n) {
            float sum = 0f;
            for (int i = 0; i < n; i++) sum += cost[i][perm[i]];
            if (sum < best[0]) best[0] = sum;
            return;
        }
        for (int i = idx; i < n; i++) {
            int tmp = perm[idx]; perm[idx] = perm[i]; perm[i] = tmp;
            permuteAssign(cost, perm, idx + 1, best);
            tmp = perm[idx]; perm[idx] = perm[i]; perm[i] = tmp;
        }
    }

    private static float strokeDistance(NormStroke a, NormStroke b) {
        if (a.isLoop && b.isLoop) {
            float best = Float.MAX_VALUE;
            for (int shift = 0; shift < POINTS_PER_STROKE; shift += 2) {
                float fwd = 0f;
                float rev = 0f;
                for (int i = 0; i < POINTS_PER_STROKE; i++) {
                    int fi = (i + shift) % POINTS_PER_STROKE;
                    int ri = (POINTS_PER_STROKE - 1 - i + shift) % POINTS_PER_STROKE;
                    fwd += dist(a.xs[i], a.ys[i], b.xs[fi], b.ys[fi]);
                    rev += dist(a.xs[i], a.ys[i], b.xs[ri], b.ys[ri]);
                }
                best = Math.min(best, Math.min(fwd, rev) / POINTS_PER_STROKE);
            }
            return best;
        }
        float fwd = 0f;
        float rev = 0f;
        for (int i = 0; i < POINTS_PER_STROKE; i++) {
            int ri = POINTS_PER_STROKE - 1 - i;
            fwd += dist(a.xs[i], a.ys[i], b.xs[i], b.ys[i]);
            rev += dist(a.xs[i], a.ys[i], b.xs[ri], b.ys[ri]);
        }
        fwd /= POINTS_PER_STROKE;
        rev /= POINTS_PER_STROKE;
        return Math.min(fwd, rev + 0.045f);
    }

    private static float mergedPolylineDistance(List<NormStroke> a, List<NormStroke> b) {
        // Point-cloud fallback only when stroke counts differ by 1
        List<float[]> pa = flatten(a);
        List<float[]> pb = flatten(b);
        return (directedCloud(pa, pb) + directedCloud(pb, pa)) * 0.5f;
    }

    private static List<float[]> flatten(List<NormStroke> strokes) {
        List<float[]> out = new ArrayList<>();
        for (NormStroke s : strokes) {
            for (int i = 0; i < POINTS_PER_STROKE; i += 2) {
                out.add(new float[]{s.xs[i], s.ys[i]});
            }
        }
        return out;
    }

    private static float directedCloud(List<float[]> from, List<float[]> to) {
        float sum = 0f;
        for (float[] p : from) {
            float best = Float.MAX_VALUE;
            for (float[] q : to) {
                float d = dist(p[0], p[1], q[0], q[1]);
                if (d < best) best = d;
            }
            sum += best;
        }
        return sum / Math.max(1, from.size());
    }

    // ==================== NORMALIZATION ====================

    private static List<NormStroke> normalizeStrokes(List<List<float[]>> rawStrokes, float[] box) {
        float size = Math.max(box[2] - box[0], box[3] - box[1]);
        if (size < 1e-4f) size = 1f;
        float cx = (box[0] + box[2]) * 0.5f;
        float cy = (box[1] + box[3]) * 0.5f;

        List<NormStroke> out = new ArrayList<>(rawStrokes.size());
        for (List<float[]> stroke : rawStrokes) {
            List<float[]> resampled = resampleSingle(stroke, POINTS_PER_STROKE);
            float[] xs = new float[POINTS_PER_STROKE];
            float[] ys = new float[POINTS_PER_STROKE];
            float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
            float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
            for (int i = 0; i < POINTS_PER_STROKE; i++) {
                xs[i] = (resampled.get(i)[0] - cx) / size;
                ys[i] = (resampled.get(i)[1] - cy) / size;
                if (xs[i] < minX) minX = xs[i];
                if (xs[i] > maxX) maxX = xs[i];
                if (ys[i] < minY) minY = ys[i];
                if (ys[i] > maxY) maxY = ys[i];
            }
            float pathLen = 0f;
            for (int i = 1; i < POINTS_PER_STROKE; i++) {
                pathLen += dist(xs[i - 1], ys[i - 1], xs[i], ys[i]);
            }
            float chord = dist(xs[0], ys[0], xs[POINTS_PER_STROKE - 1], ys[POINTS_PER_STROKE - 1]);
            float straightness = pathLen > 1e-4f ? chord / pathLen : 1f;
            float sw = maxX - minX;
            float sh = maxY - minY;
            boolean isLoop = pathLen > 1.35f && chord < 0.32f && sw > 0.25f && sh > 0.25f;
            boolean isVert = sh > 0.45f && sw < sh * 0.38f;
            boolean isHoriz = sw > 0.35f && sh < sw * 0.38f;
            out.add(new NormStroke(xs, ys, straightness, isLoop, isVert, isHoriz));
        }
        return out;
    }

    private static List<float[]> resampleSingle(List<float[]> pts, int n) {
        if (pts.size() == 1) {
            List<float[]> single = new ArrayList<>(n);
            for (int i = 0; i < n; i++) single.add(pts.get(0));
            return single;
        }
        float total = 0f;
        for (int i = 1; i < pts.size(); i++) {
            total += dist(pts.get(i - 1)[0], pts.get(i - 1)[1], pts.get(i)[0], pts.get(i)[1]);
        }
        float step = total / Math.max(1, n - 1);
        List<float[]> out = new ArrayList<>(n);
        out.add(pts.get(0));
        if (step < 1e-4f) {
            while (out.size() < n) out.add(pts.get(0));
            return out;
        }
        float D = 0f;
        float[] prev = pts.get(0);
        int idx = 1;
        while (idx < pts.size() && out.size() < n) {
            float[] cur = pts.get(idx);
            float d = dist(prev[0], prev[1], cur[0], cur[1]);
            if (D + d >= step) {
                float t = (step - D) / Math.max(1e-5f, d);
                float[] q = new float[]{prev[0] + t * (cur[0] - prev[0]), prev[1] + t * (cur[1] - prev[1])};
                out.add(q);
                prev = q;
                D = 0f;
            } else {
                D += d;
                prev = cur;
                idx++;
            }
        }
        while (out.size() < n) out.add(pts.get(pts.size() - 1));
        return out;
    }

    private static float[] computeBox(List<List<float[]>> strokes) {
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (List<float[]> st : strokes) {
            for (float[] p : st) {
                if (p[0] < minX) minX = p[0];
                if (p[1] < minY) minY = p[1];
                if (p[0] > maxX) maxX = p[0];
                if (p[1] > maxY) maxY = p[1];
            }
        }
        return new float[]{minX, minY, maxX, maxY};
    }

    private static float dist(float x1, float y1, float x2, float y2) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    // ==================== RICH HANDWRITING TEMPLATES ====================

    private void add(char ch, float[][]... strokes) {
        templates.add(new Template(ch, strokes));
    }

    private void initTemplates() {
        // ---- LOWERCASE a-z (multiple realistic print & cursive variants) ----
        // a (standard, 2-stroke, double-story, and single-story with diagonal down-right tail)
        add('a', new float[][]{{74,38},{50,24},{24,38},{20,66},{38,86},{68,78},{76,48},{76,88},{86,92}});
        add('a', new float[][]{{74,34},{46,24},{22,42},{22,74},{46,88},{72,68},{76,34},{78,76},{92,102}});
        add('a', new float[][]{{76,40},{52,25},{24,42},{24,72},{50,86},{76,72},{76,40}}, new float[][]{{76,32},{76,90}});
        add('a', new float[][]{{28,32},{56,22},{76,36},{76,88},{52,90},{24,78},{26,56},{56,52},{76,58}});
        // b
        add('b', new float[][]{{24,6},{24,94},{24,56},{50,40},{78,52},{78,78},{52,94},{24,84}});
        add('b', new float[][]{{24,6},{24,94}}, new float[][]{{24,50},{56,40},{78,56},{74,82},{48,94},{24,86}});
        // c
        add('c', new float[][]{{80,30},{54,20},{24,38},{20,64},{34,86},{60,90},{82,78}});
        // d
        add('d', new float[][]{{76,48},{52,38},{24,52},{24,80},{52,92},{76,76},{76,6},{76,94}});
        add('d', new float[][]{{76,48},{50,38},{24,54},{24,80},{52,92},{76,76}}, new float[][]{{76,6},{76,94}});
        // e
        add('e', new float[][]{{22,58},{80,54},{76,32},{50,22},{24,40},{22,70},{44,88},{80,82}});
        add('e', new float[][]{{24,66},{62,56},{76,36},{56,22},{28,36},{22,68},{44,88},{80,84}});
        // f
        add('f', new float[][]{{78,12},{58,6},{42,20},{42,94}}, new float[][]{{20,44},{72,44}});
        // g
        add('g', new float[][]{{76,36},{48,22},{22,40},{24,64},{52,70},{76,50},{76,96},{54,114},{26,106}});
        // h
        add('h', new float[][]{{24,6},{24,94},{24,54},{48,38},{74,48},{76,94}});
        add('h', new float[][]{{24,6},{24,94}}, new float[][]{{24,54},{50,38},{74,48},{76,94}});
        // i
        add('i', new float[][]{{50,34},{50,92}}, new float[][]{{50,12},{52,16}});
        add('i', new float[][]{{50,34},{50,88},{62,92}});
        // j
        add('j', new float[][]{{58,32},{58,96},{40,112},{20,104}}, new float[][]{{58,12},{60,16}});
        add('j', new float[][]{{58,32},{58,96},{40,112},{20,104}});
        // k
        add('k', new float[][]{{24,6},{24,94}}, new float[][]{{76,36},{26,64},{78,94}});
        add('k', new float[][]{{24,6},{24,94}}, new float[][]{{74,36},{26,62}}, new float[][]{{40,54},{78,94}});
        // l (straight vertical, slight slant, curved hook, cursive loop)
        add('l', new float[][]{{50,6},{50,94}});
        add('l', new float[][]{{56,6},{44,94}});
        add('l', new float[][]{{48,6},{48,86},{64,94}});
        add('l', new float[][]{{30,86},{58,42},{62,12},{48,6},{38,34},{42,84},{66,94}});
        // m
        add('m', new float[][]{{12,34},{12,92},{12,50},{30,34},{48,48},{48,92},{48,48},{68,34},{88,48},{88,92}});
        add('m', new float[][]{{12,92},{12,34},{32,34},{48,50},{48,92},{48,48},{68,34},{88,50},{88,92}});
        // n
        add('n', new float[][]{{22,34},{22,92},{22,52},{48,34},{74,46},{78,92}});
        add('n', new float[][]{{22,92},{22,34},{48,34},{76,48},{78,92}});
        // o (multiple start points + both directions so ANY hand-drawn 'o' hits dead center!)
        add('o', new float[][]{{50,22},{22,40},{20,68},{48,90},{78,72},{78,40},{50,22}});
        add('o', new float[][]{{50,22},{78,40},{78,72},{48,90},{20,68},{22,40},{50,22}});
        add('o', new float[][]{{76,46},{52,22},{22,40},{22,72},{50,90},{78,70},{76,46}});
        add('o', new float[][]{{56,22},{26,34},{20,66},{46,90},{76,74},{78,42},{52,22},{64,26}});
        // p
        add('p', new float[][]{{24,30},{24,112}}, new float[][]{{24,38},{56,28},{78,46},{74,74},{48,84},{24,76}});
        add('p', new float[][]{{24,112},{24,32},{56,28},{78,46},{74,74},{48,84},{24,76}});
        // q
        add('q', new float[][]{{76,38},{48,28},{22,46},{24,74},{52,84},{76,68},{76,34},{76,112}});
        // r
        add('r', new float[][]{{26,34},{26,92},{26,56},{48,34},{74,36}});
        add('r', new float[][]{{26,34},{26,92}}, new float[][]{{26,54},{50,34},{76,38}});
        // s
        add('s', new float[][]{{76,30},{50,20},{24,34},{30,52},{66,62},{78,78},{54,92},{24,84}});
        // t
        add('t', new float[][]{{48,8},{48,86},{66,92}}, new float[][]{{22,36},{76,36}});
        add('t', new float[][]{{48,8},{48,92}}, new float[][]{{22,36},{76,36}});
        // u
        add('u', new float[][]{{22,32},{24,76},{46,92},{74,76},{76,32},{76,92}});
        add('u', new float[][]{{22,32},{24,76},{48,92},{74,76},{76,32}});
        // v
        add('v', new float[][]{{20,30},{50,92},{80,30}});
        // w
        add('w', new float[][]{{12,30},{28,92},{50,48},{72,92},{88,30}});
        // x
        add('x', new float[][]{{22,30},{78,92}}, new float[][]{{78,30},{22,92}});
        // y
        add('y', new float[][]{{22,30},{48,74}}, new float[][]{{78,30},{34,112}});
        add('y', new float[][]{{22,30},{28,70},{52,78},{76,30},{74,96},{46,114},{24,104}});
        // z
        add('z', new float[][]{{22,32},{78,32},{22,90},{78,90}});

        // ---- UPPERCASE A-Z (with realistic multi-stroke & simplified variants) ----
        add('A', new float[][]{{16,94},{50,8},{84,94}}, new float[][]{{28,62},{72,62}});
        add('A', new float[][]{{50,8},{16,94}}, new float[][]{{50,8},{84,94}}, new float[][]{{28,62},{72,62}});
        add('B', new float[][]{{22,8},{22,94}}, new float[][]{{22,10},{62,10},{76,28},{60,48},{22,50},{68,52},{82,74},{64,94},{22,94}});
        add('C', new float[][]{{82,22},{54,8},{22,28},{18,60},{30,86},{60,94},{84,80}});
        add('D', new float[][]{{22,8},{22,94}}, new float[][]{{22,10},{62,14},{84,48},{66,88},{22,94}});
        // E (4-stroke, 3-stroke L+2bars, 2-stroke C+mid, 1-stroke rounded E)
        add('E', new float[][]{{22,10},{22,92}}, new float[][]{{22,10},{78,10}}, new float[][]{{22,50},{68,50}}, new float[][]{{22,92},{78,92}});
        add('E', new float[][]{{22,10},{22,92},{78,92}}, new float[][]{{22,10},{78,10}}, new float[][]{{22,50},{68,50}});
        add('E', new float[][]{{78,10},{22,10},{22,92},{78,92}}, new float[][]{{22,50},{68,50}});
        add('E', new float[][]{{78,14},{48,8},{22,26},{24,48},{62,50},{24,52},{22,78},{48,94},{80,88}});
        // F
        add('F', new float[][]{{22,94},{22,10},{78,10}}, new float[][]{{22,50},{66,50}});
        add('F', new float[][]{{22,10},{22,94}}, new float[][]{{22,10},{78,10}}, new float[][]{{22,50},{66,50}});
        // G
        add('G', new float[][]{{80,22},{50,8},{20,30},{18,68},{44,94},{78,86},{78,56},{52,56}});
        // H (classic 3-stroke, serif 3-stroke with curved bar, and 2-stroke serif + curved-bar-stem)
        add('H', new float[][]{{22,8},{22,94}}, new float[][]{{78,8},{78,94}}, new float[][]{{22,50},{78,50}});
        add('H', new float[][]{{12,24},{26,8},{22,94}}, new float[][]{{78,10},{74,90},{84,94}}, new float[][]{{20,54},{52,54},{76,38}});
        add('H', new float[][]{{12,24},{26,8},{22,94}}, new float[][]{{22,54},{52,54},{78,10},{74,90},{84,94}});
        // I
        add('I', new float[][]{{50,8},{50,94}}, new float[][]{{28,10},{72,10}}, new float[][]{{28,94},{72,94}});
        add('I', new float[][]{{50,8},{50,94}});
        // J
        add('J', new float[][]{{68,10},{68,78},{48,94},{22,82}});
        add('J', new float[][]{{68,10},{68,78},{48,94},{22,82}}, new float[][]{{38,10},{82,10}});
        // K
        add('K', new float[][]{{22,8},{22,94}}, new float[][]{{78,12},{24,52},{80,94}});
        add('K', new float[][]{{22,8},{22,94}}, new float[][]{{76,12},{24,52}}, new float[][]{{36,46},{80,94}});
        // L
        add('L', new float[][]{{24,8},{24,92},{80,92}});
        // M
        add('M', new float[][]{{14,94},{14,10},{50,58},{86,10},{86,94}});
        add('M', new float[][]{{14,10},{14,94}}, new float[][]{{14,10},{50,58},{86,10},{86,94}});
        // N
        add('N', new float[][]{{20,94},{20,10},{80,94},{80,10}});
        add('N', new float[][]{{20,10},{20,94}}, new float[][]{{20,10},{80,94},{80,10}});
        // O
        add('O', new float[][]{{50,8},{18,32},{18,72},{50,94},{82,72},{82,32},{50,8}});
        add('O', new float[][]{{50,8},{82,32},{82,72},{50,94},{18,72},{18,32},{50,8}});
        // P
        add('P', new float[][]{{24,94},{24,10},{64,10},{80,30},{64,52},{24,52}});
        add('P', new float[][]{{24,10},{24,94}}, new float[][]{{24,10},{64,10},{80,30},{64,52},{24,52}});
        // Q
        add('Q', new float[][]{{50,8},{18,32},{18,72},{50,94},{82,72},{82,32},{50,8}}, new float[][]{{56,68},{86,98}});
        // R
        add('R', new float[][]{{24,94},{24,10},{64,10},{78,30},{60,52},{24,52},{78,94}});
        add('R', new float[][]{{24,10},{24,94}}, new float[][]{{24,10},{64,10},{78,30},{60,52},{24,52},{78,94}});
        // S
        add('S', new float[][]{{78,22},{50,8},{22,22},{28,44},{68,58},{80,78},{52,94},{20,82}});
        // T
        add('T', new float[][]{{14,10},{86,10}}, new float[][]{{50,10},{50,94}});
        // U
        add('U', new float[][]{{20,10},{22,74},{50,94},{78,74},{80,10}});
        // V
        add('V', new float[][]{{16,10},{50,94},{84,10}});
        // W
        add('W', new float[][]{{10,10},{28,94},{50,42},{72,94},{90,10}});
        // X
        add('X', new float[][]{{18,10},{82,94}}, new float[][]{{82,10},{18,94}});
        // Y (2-stroke v+stem, 2-stroke left-arm + long-right-diagonal, 3-stroke, 1-stroke)
        add('Y', new float[][]{{18,10},{50,52},{82,10}}, new float[][]{{50,52},{50,94}});
        add('Y', new float[][]{{18,10},{50,52}}, new float[][]{{82,10},{50,52},{50,94}});
        add('Y', new float[][]{{18,10},{50,54}}, new float[][]{{82,10},{34,94}});
        add('Y', new float[][]{{18,10},{50,52}}, new float[][]{{82,10},{50,52}}, new float[][]{{50,52},{50,94}});
        add('Y', new float[][]{{18,10},{50,52},{82,10},{50,52},{50,94}});
        // Z
        add('Z', new float[][]{{18,12},{82,12},{18,92},{82,92}});

        // ---- DIGITS 0-9 (only used in NUMBERS or MIXED mode) ----
        add('0', new float[][]{{50,10},{24,35},{24,70},{50,94},{76,70},{76,35},{50,10}});
        add('1', new float[][]{{34,26},{52,10},{52,94}});
        add('1', new float[][]{{50,10},{50,94}});
        add('2', new float[][]{{22,28},{48,10},{76,24},{68,50},{20,92},{82,92}});
        add('3', new float[][]{{24,18},{58,10},{76,28},{50,48},{78,68},{58,94},{22,86}});
        add('4', new float[][]{{66,94},{66,10},{18,64},{84,64}});
        add('4', new float[][]{{24,10},{24,54},{80,54}}, new float[][]{{66,10},{66,94}});
        add('5', new float[][]{{76,12},{26,12},{24,48},{56,44},{78,64},{62,92},{24,88}});
        add('6', new float[][]{{68,12},{36,24},{20,60},{36,92},{72,84},{74,56},{46,48},{22,60}});
        add('7', new float[][]{{20,12},{80,12},{40,94}});
        add('8', new float[][]{{50,10},{24,26},{50,50},{78,74},{50,94},{22,74},{50,50},{76,26},{50,10}});
        add('9', new float[][]{{74,34},{50,12},{24,28},{30,52},{60,52},{74,34},{64,94}});

        // ---- PUNCTUATION ----
        add(',', new float[][]{{55,68},{48,88},{36,102}});
        add('?', new float[][]{{26,26},{50,10},{76,24},{66,46},{50,58},{50,74}}, new float[][]{{50,90},{50,95}});
        add('!', new float[][]{{50,10},{50,72}}, new float[][]{{50,88},{50,95}});
    }
}
