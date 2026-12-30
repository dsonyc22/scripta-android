package com.scripta.app.handwriting;

import com.scripta.app.data.Models;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Scripta Handwriting Engine v2:
 * 1. Stroke-proximity character clustering (merges strokes only when polylines truly intersect/touch
 *    or form an overhead diacritic — prevents overhanging bars of E/F/T from swallowing adjacent 'l'/'i').
 * 2. Word-relative vertical metrics (cap-height, x-height, baseline) passed into HandwritingRecognizer v2.
 * 3. Beam search over top-3 character candidates per position ranked with SpanishDictionary
 *    (works for short words like "Yo", "El", "La" as well as long words and accented words).
 */
public class HandwritingEngine {

    public static class RecognitionResult {
        public final String primaryText;
        public final List<String> suggestions;

        public RecognitionResult(String primaryText, List<String> suggestions) {
            this.primaryText = primaryText;
            this.suggestions = suggestions;
        }
    }

    private static class RawStroke {
        List<float[]> pts = new ArrayList<>();
        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        boolean fromCursiveSplit = false;

        float width() { return Math.max(1f, maxX - minX); }
        float height() { return Math.max(1f, maxY - minY); }
        float centerX() { return (minX + maxX) * 0.5f; }
        float centerY() { return (minY + maxY) * 0.5f; }
    }

    private static class CharCluster {
        List<RawStroke> strokes = new ArrayList<>();
        String diacritic = null; // DOT, ACUTE, TILDE
        boolean hasCursiveSplit = false;
        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;

        void addStroke(RawStroke s) {
            strokes.add(s);
            if (s.fromCursiveSplit) hasCursiveSplit = true;
            minX = Math.min(minX, s.minX);
            maxX = Math.max(maxX, s.maxX);
            minY = Math.min(minY, s.minY);
            maxY = Math.max(maxY, s.maxY);
        }

        float width() { return Math.max(1f, maxX - minX); }
        float height() { return Math.max(1f, maxY - minY); }
        float centerX() { return (minX + maxX) * 0.5f; }
    }

    private final HandwritingRecognizer recognizer = new HandwritingRecognizer();
    private final SpanishDictionary dictionary = new SpanishDictionary();
    private HandwritingRecognizer.InputMode inputMode = HandwritingRecognizer.InputMode.LETTERS;

    public void setInputMode(HandwritingRecognizer.InputMode mode) {
        this.inputMode = mode != null ? mode : HandwritingRecognizer.InputMode.LETTERS;
    }

    public HandwritingRecognizer.InputMode getInputMode() {
        return inputMode;
    }

    public RecognitionResult recognizeStrokes(List<Models.InkStroke> inkStrokes) {
        if (inkStrokes == null || inkStrokes.isEmpty()) {
            return new RecognitionResult("", Collections.emptyList());
        }
        List<RawStroke> rawStrokes = new ArrayList<>();
        for (Models.InkStroke is : inkStrokes) {
            if (is.points == null || is.points.isEmpty()) continue;
            RawStroke rs = new RawStroke();
            for (Models.InkPoint p : is.points) {
                rs.pts.add(new float[]{p.x, p.y});
                if (p.x < rs.minX) rs.minX = p.x;
                if (p.x > rs.maxX) rs.maxX = p.x;
                if (p.y < rs.minY) rs.minY = p.y;
                if (p.y > rs.maxY) rs.maxY = p.y;
            }
            rawStrokes.add(rs);
        }
        return recognizeRawStrokes(rawStrokes);
    }

    public RecognitionResult recognizePointLists(List<List<float[]>> strokePointLists) {
        List<RawStroke> rawStrokes = new ArrayList<>();
        for (List<float[]> pts : strokePointLists) {
            if (pts == null || pts.isEmpty()) continue;
            RawStroke rs = new RawStroke();
            for (float[] p : pts) {
                rs.pts.add(p);
                if (p[0] < rs.minX) rs.minX = p[0];
                if (p[0] > rs.maxX) rs.maxX = p[0];
                if (p[1] < rs.minY) rs.minY = p[1];
                if (p[1] > rs.maxY) rs.maxY = p[1];
            }
            rawStrokes.add(rs);
        }
        return recognizeRawStrokes(rawStrokes);
    }

    private RecognitionResult recognizeRawStrokes(List<RawStroke> rawStrokes) {
        if (rawStrokes.isEmpty()) {
            return new RecognitionResult("", Collections.emptyList());
        }

        // Reference line height = 75th percentile of stroke heights
        List<Float> heights = new ArrayList<>();
        for (RawStroke s : rawStrokes) heights.add(s.height());
        Collections.sort(heights);
        int p75Idx = Math.min(heights.size() - 1, Math.round((heights.size() - 1) * 0.75f));
        float refH = Math.max(24f, heights.get(p75Idx));

        // Step -1: Automatic italic de-slant!
        // Natural human handwriting is typically slanted 10-25 deg to the right, causing tall letters
        // (like H or l) to overhang adjacent letters horizontally. Estimate slant from tall strokes
        // and shear upright before clustering and recognition.
        rawStrokes = autoDeslant(rawStrokes, refH);

        // Step 0: Cursive / connected-word pre-segmentation!
        // If a single freehand stroke is clearly wider than a single letter (width > 1.55 * height,
        // and not a flat horizontal bar), split it at ligature valleys into letter sub-strokes.
        List<RawStroke> expandedStrokes = new ArrayList<>();
        for (RawStroke s : rawStrokes) {
            if (shouldSplitCursiveStroke(s, refH)) {
                expandedStrokes.addAll(splitCursiveStroke(s, refH));
            } else {
                expandedStrokes.add(s);
            }
        }
        rawStrokes = expandedStrokes;

        // Recompute refH after any cursive splitting
        heights.clear();
        for (RawStroke s : rawStrokes) heights.add(s.height());
        Collections.sort(heights);
        p75Idx = Math.min(heights.size() - 1, Math.round((heights.size() - 1) * 0.75f));
        refH = Math.max(24f, heights.get(p75Idx));

        // Step 1: Separate small overhead diacritics (dots, accents, tildes) and flat crossbars from letter body strokes
        List<RawStroke> bodyStrokes = new ArrayList<>();
        List<RawStroke> smallMarks = new ArrayList<>();
        for (RawStroke s : rawStrokes) {
            boolean isSmallMark = rawStrokes.size() > 1
                    && s.height() < refH * 0.34f
                    && s.width() < refH * 1.15f;
            if (isSmallMark) {
                smallMarks.add(s);
            } else {
                bodyStrokes.add(s);
            }
        }
        if (bodyStrokes.isEmpty()) {
            bodyStrokes.addAll(smallMarks);
            smallMarks.clear();
        }

        // Step 2: Cluster body strokes using STRICT STROKE CONTACT / INTERSECTION
        // Two strokes merge ONLY when they genuinely touch or intersect (d <= 0.038 * refH),
        // preventing adjacent letters like H, o, l, a (15-25px apart) from gluing into one blob!
        List<CharCluster> clusters = new ArrayList<>();
        for (RawStroke s : bodyStrokes) {
            if (s.fromCursiveSplit) {
                CharCluster nc = new CharCluster();
                nc.addStroke(s);
                clusters.add(nc);
                continue;
            }
            List<CharCluster> touching = new ArrayList<>();
            CharCluster closestFallback = null;
            float closestDist = Float.MAX_VALUE;
            for (CharCluster c : clusters) {
                if (c.hasCursiveSplit) continue;
                float d = minDistanceStrokeToCluster(s, c);
                if (d <= refH * 0.038f && hasVerticalOverlap(s, c, refH)) {
                    touching.add(c);
                } else if (shouldMergeStrokeIntoCluster(s, c, refH) && d < closestDist) {
                    closestDist = d;
                    closestFallback = c;
                }
            }
            if (!touching.isEmpty()) {
                CharCluster primary = touching.get(0);
                primary.addStroke(s);
                for (int m = 1; m < touching.size(); m++) {
                    CharCluster other = touching.get(m);
                    for (RawStroke os : other.strokes) primary.addStroke(os);
                    clusters.remove(other);
                }
            } else if (closestFallback != null) {
                closestFallback.addStroke(s);
            } else {
                CharCluster nc = new CharCluster();
                nc.addStroke(s);
                clusters.add(nc);
            }
        }

        // Step 3: Attach small marks as crossbars (merging only genuinely touching clusters), overhead diacritics, or punctuation
        for (RawStroke mark : smallMarks) {
            List<CharCluster> bridged = new ArrayList<>();
            CharCluster closestTouch = null;
            float closestTouchDist = Float.MAX_VALUE;
            for (CharCluster c : clusters) {
                float d = minDistanceStrokeToCluster(mark, c);
                boolean withinY = mark.centerY() >= c.minY - refH * 0.08f && mark.centerY() <= c.maxY + refH * 0.08f;
                if (withinY && d <= refH * 0.045f) {
                    bridged.add(c);
                } else if (withinY && d < refH * 0.09f && d < closestTouchDist) {
                    closestTouchDist = d;
                    closestTouch = c;
                }
            }
            if (!bridged.isEmpty()) {
                CharCluster primary = bridged.get(0);
                primary.addStroke(mark);
                for (int m = 1; m < bridged.size(); m++) {
                    CharCluster other = bridged.get(m);
                    for (RawStroke os : other.strokes) primary.addStroke(os);
                    clusters.remove(other);
                }
                continue;
            }
            if (closestTouch != null) {
                closestTouch.addStroke(mark);
                continue;
            }

            // 3b. Is it an overhead diacritic (dot of i/j, acute accent á/é/í/ó/ú, tilde ñ)?
            CharCluster target = null;
            float bestDx = Float.MAX_VALUE;
            for (CharCluster c : clusters) {
                float dx = Math.abs(mark.centerX() - c.centerX());
                boolean above = mark.maxY <= c.minY + c.height() * 0.30f && mark.minY >= c.minY - refH * 0.85f;
                if (above && dx < Math.max(c.width() * 0.85f, refH * 0.50f) && dx < bestDx) {
                    bestDx = dx;
                    target = c;
                }
            }
            if (target != null) {
                target.diacritic = classifyDiacritic(mark);
            } else {
                CharCluster punct = new CharCluster();
                punct.addStroke(mark);
                clusters.add(punct);
            }
        }

        // Sort clusters left-to-right
        Collections.sort(clusters, Comparator.comparingDouble(CharCluster::centerX));

        // Step 4: Group clusters into words separated by clear horizontal spaces
        List<Float> widths = new ArrayList<>();
        for (CharCluster c : clusters) widths.add(Math.max(c.width(), refH * 0.25f));
        Collections.sort(widths);
        float medianW = Math.max(20f, widths.get(widths.size() / 2));

        List<List<CharCluster>> wordGroups = new ArrayList<>();
        List<CharCluster> currentWord = new ArrayList<>();
        for (CharCluster c : clusters) {
            if (!currentWord.isEmpty()) {
                CharCluster prev = currentWord.get(currentWord.size() - 1);
                float gap = c.minX - prev.maxX;
                if (gap > Math.max(medianW * 0.90f, refH * 0.65f)) {
                    wordGroups.add(currentWord);
                    currentWord = new ArrayList<>();
                }
            }
            currentWord.add(c);
        }
        if (!currentWord.isEmpty()) wordGroups.add(currentWord);

        // Step 5: Recognize each word
        StringBuilder primaryPhrase = new StringBuilder();
        List<List<String>> perWordSuggestions = new ArrayList<>();
        for (int wIdx = 0; wIdx < wordGroups.size(); wIdx++) {
            List<String> wordCands = recognizeWord(wordGroups.get(wIdx));
            perWordSuggestions.add(wordCands);
            if (wIdx > 0) primaryPhrase.append(' ');
            if (!wordCands.isEmpty()) primaryPhrase.append(wordCands.get(0));
        }

        Set<String> finalSuggestions = new LinkedHashSet<>();
        String primary = primaryPhrase.toString().trim();
        if (!primary.isEmpty()) finalSuggestions.add(primary);

        if (wordGroups.size() == 1 && !perWordSuggestions.isEmpty()) {
            for (String s : perWordSuggestions.get(0)) {
                finalSuggestions.add(s);
                if (finalSuggestions.size() >= 4) break;
            }
        } else if (wordGroups.size() > 1) {
            List<String> last = perWordSuggestions.get(perWordSuggestions.size() - 1);
            String prefix = primary.contains(" ") ? primary.substring(0, primary.lastIndexOf(' ') + 1) : "";
            for (int i = 1; i < last.size() && finalSuggestions.size() < 4; i++) {
                finalSuggestions.add(prefix + last.get(i));
            }
        }
        return new RecognitionResult(primary, new ArrayList<>(finalSuggestions));
    }

    /**
     * Decides whether stroke `s` is part of the same letter as cluster `c`.
     * Uses real geometric polyline proximity (so touching strokes like E, H, A, T, Y, t, X merge,
     * while an adjacent non-touching 'l' next to 'E' stays separate!).
     */
    // ==================== CURSIVE CONNECTED-WORD SPLITTER ====================

    private static boolean shouldSplitCursiveStroke(RawStroke s, float refH) {
        if (s.pts.size() < 8) return false;
        float w = s.width();
        float h = s.height();
        if (h < refH * 0.45f || w < 65f) return false;
        float pathLen = 0f;
        for (int i = 1; i < s.pts.size(); i++) {
            pathLen += (float) Math.hypot(s.pts.get(i)[0] - s.pts.get(i - 1)[0], s.pts.get(i)[1] - s.pts.get(i - 1)[1]);
        }
        return (w > h * 1.55f) || (w > h * 0.92f && pathLen > h * 4.0f);
    }

    private static List<RawStroke> splitCursiveStroke(RawStroke s, float refH) {
        // Resample densely along path length so split detection works consistently across speeds
        List<float[]> dense = resampleDense(s.pts, 80);
        int n = dense.size();
        float w = s.width();
        float h = s.height();
        int estLetters = Math.max(2, Math.min(8, Math.round(w / (h * 0.65f))));

        // Find ligature cut indices: points moving rightward near the lower half of the stroke
        // spaced roughly evenly across the stroke's horizontal span
        List<Integer> cuts = new ArrayList<>();
        cuts.add(0);
        float expectedStepX = w / (float) estLetters;

        for (int k = 1; k < estLetters; k++) {
            float targetX = s.minX + expectedStepX * k;
            float tolX = expectedStepX * 0.42f;
            int bestIdx = -1;
            float bestCost = Float.MAX_VALUE;
            int prevCut = cuts.get(cuts.size() - 1);

            for (int i = prevCut + 5; i < n - 5; i++) {
                float[] p = dense.get(i);
                float dxTarget = Math.abs(p[0] - targetX);
                if (dxTarget > tolX) continue;

                // Prefer rightward-moving points near lower ligature zone (y between 45% and 95% of height)
                float[] pPrev = dense.get(Math.max(0, i - 2));
                float[] pNext = dense.get(Math.min(n - 1, i + 2));
                float vx = pNext[0] - pPrev[0];
                float normY = (p[1] - s.minY) / Math.max(1f, h);

                float cost = (dxTarget / Math.max(1f, expectedStepX)) * 1.2f;
                if (vx <= 0f) cost += 1.5f; // strongly prefer rightward connecting ligature
                cost += Math.abs(normY - 0.72f) * 0.8f;

                if (cost < bestCost) {
                    bestCost = cost;
                    bestIdx = i;
                }
            }
            if (bestIdx > prevCut + 4 && bestIdx < n - 4) {
                cuts.add(bestIdx);
            }
        }
        cuts.add(n - 1);

        if (cuts.size() <= 2) {
            return Collections.singletonList(s);
        }

        List<RawStroke> parts = new ArrayList<>();
        for (int c = 0; c < cuts.size() - 1; c++) {
            int start = cuts.get(c);
            int end = cuts.get(c + 1);
            if (end - start < 3) continue;
            RawStroke part = new RawStroke();
            part.fromCursiveSplit = true;
            for (int i = start; i <= end; i++) {
                float[] pt = dense.get(i);
                part.pts.add(pt);
                if (pt[0] < part.minX) part.minX = pt[0];
                if (pt[0] > part.maxX) part.maxX = pt[0];
                if (pt[1] < part.minY) part.minY = pt[1];
                if (pt[1] > part.maxY) part.maxY = pt[1];
            }
            parts.add(part);
        }
        return parts.isEmpty() ? Collections.singletonList(s) : parts;
    }

    private static List<float[]> resampleDense(List<float[]> pts, int count) {
        if (pts.size() <= 1) return pts;
        float total = 0f;
        for (int i = 1; i < pts.size(); i++) {
            total += (float) Math.hypot(pts.get(i)[0] - pts.get(i - 1)[0], pts.get(i)[1] - pts.get(i - 1)[1]);
        }
        float step = total / Math.max(1, count - 1);
        List<float[]> out = new ArrayList<>(count);
        out.add(pts.get(0));
        if (step < 1e-4f) return pts;
        float acc = 0f;
        float[] prev = pts.get(0);
        int idx = 1;
        while (idx < pts.size() && out.size() < count) {
            float[] cur = pts.get(idx);
            float d = (float) Math.hypot(cur[0] - prev[0], cur[1] - prev[1]);
            if (acc + d >= step) {
                float t = (step - acc) / Math.max(1e-5f, d);
                float[] q = new float[]{prev[0] + t * (cur[0] - prev[0]), prev[1] + t * (cur[1] - prev[1])};
                out.add(q);
                prev = q;
                acc = 0f;
            } else {
                acc += d;
                prev = cur;
                idx++;
            }
        }
        while (out.size() < count) out.add(pts.get(pts.size() - 1));
        return out;
    }

    // ==================== AUTO ITALIC DE-SLANT ====================

    /**
     * Estimates global italic slant from predominantly vertical stroke segments (e.g. stems of H, l, b, d, t, E)
     * and applies a gentle inverse horizontal shear so slanted natural handwriting stands upright.
     */
    private static List<RawStroke> autoDeslant(List<RawStroke> strokes, float refH) {
        if (strokes.isEmpty()) return strokes;

        float sumDx = 0f;
        float sumDy = 0f;
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;

        for (RawStroke s : strokes) {
            if (s.minY < minY) minY = s.minY;
            if (s.maxY > maxY) maxY = s.maxY;
            for (int i = 1; i < s.pts.size(); i++) {
                float dx = s.pts.get(i)[0] - s.pts.get(i - 1)[0];
                float dy = s.pts.get(i)[1] - s.pts.get(i - 1)[1];
                float adx = Math.abs(dx);
                float ady = Math.abs(dy);
                // Only use steeply vertical segments (within ~35 deg of vertical)
                if (ady > 2.5f && adx < ady * 0.65f) {
                    // Normalize direction downward (dy > 0): right-slanted handwriting goes down-left (dx < 0)
                    if (dy < 0f) {
                        dx = -dx;
                        dy = -dy;
                    }
                    sumDx += dx;
                    sumDy += dy;
                }
            }
        }

        if (sumDy < refH * 0.45f) return strokes;
        float slope = sumDx / sumDy; // right-leaning italic has negative slope (e.g. -0.28)
        // Ignore tiny noise (< ~6 deg) and clamp extreme angles (> ~26 deg)
        if (Math.abs(slope) < 0.10f) return strokes;
        float shear = Math.max(-0.46f, Math.min(0.46f, slope));
        float midY = (minY + maxY) * 0.5f;

        List<RawStroke> upright = new ArrayList<>(strokes.size());
        for (RawStroke s : strokes) {
            RawStroke ns = new RawStroke();
            ns.fromCursiveSplit = s.fromCursiveSplit;
            for (float[] p : s.pts) {
                // To undo slope (dx = slope * dy), subtract slope * (y - midY) from x
                float ux = p[0] - shear * (p[1] - midY);
                float uy = p[1];
                ns.pts.add(new float[]{ux, uy});
                if (ux < ns.minX) ns.minX = ux;
                if (ux > ns.maxX) ns.maxX = ux;
                if (uy < ns.minY) ns.minY = uy;
                if (uy > ns.maxY) ns.maxY = uy;
            }
            upright.add(ns);
        }
        return upright;
    }

    private static boolean hasVerticalOverlap(RawStroke s, CharCluster c, float refH) {
        float vOverlap = Math.min(c.maxY, s.maxY) - Math.max(c.minY, s.minY);
        return vOverlap >= -refH * 0.20f;
    }

    private static boolean shouldMergeStrokeIntoCluster(RawStroke s, CharCluster c, float refH) {
        if (!hasVerticalOverlap(s, c, refH)) return false;

        // 1. STRICT direct polyline contact / crossing ONLY (<= 3.8% of letter height, ~8px on 220px letters!)
        float polyDist = minDistanceStrokeToCluster(s, c);
        if (polyDist <= refH * 0.038f) {
            return true;
        }

        // 2. Flat horizontal bar sitting right beside a vertical stem (e.g. slightly detached bar of E/F/H)
        boolean sIsFlatBar = s.width() > s.height() * 2.0f && s.height() < refH * 0.30f;
        if (sIsFlatBar && polyDist <= refH * 0.11f) {
            return true;
        }

        // 3. Centered vertical stem right below an upper V stroke (e.g. 2-stroke Y with small gap)
        boolean sIsThinStem = s.width() < refH * 0.28f && s.height() >= refH * 0.28f;
        if (sIsThinStem) {
            float dxCenter = Math.abs(s.centerX() - c.centerX());
            float vGap = s.minY - c.maxY;
            if (dxCenter < Math.max(c.width() * 0.28f, refH * 0.15f)
                    && vGap >= -refH * 0.12f && vGap <= refH * 0.22f) {
                return true;
            }
        }

        // 4. Strongly nested stroke inside same X span (ONLY when very close, never gluing adjacent letters)
        boolean sIsTallThin = s.height() > refH * 0.65f && s.width() < refH * 0.30f;
        if (!sIsTallThin) {
            float xOverlap = Math.min(c.maxX, s.maxX) - Math.max(c.minX, s.minX);
            float containment = xOverlap / Math.max(1f, Math.min(c.width(), s.width()));
            if (containment > 0.78f && polyDist < refH * 0.12f) {
                return true;
            }
        }
        return false;
    }

    private static float minDistanceStrokeToCluster(RawStroke s, CharCluster c) {
        float minD = Float.MAX_VALUE;
        for (RawStroke cs : c.strokes) {
            float d = minDistanceBetweenStrokes(s, cs);
            if (d < minD) minD = d;
        }
        return minD;
    }

    private static float minDistanceBetweenStrokes(RawStroke a, RawStroke b) {
        // Quick AABB lower bound
        float dxBox = Math.max(0f, Math.max(a.minX - b.maxX, b.minX - a.maxX));
        float dyBox = Math.max(0f, Math.max(a.minY - b.maxY, b.minY - a.maxY));
        float boxDist = (float) Math.hypot(dxBox, dyBox);
        if (boxDist > 60f) return boxDist;

        // Sample segment distances cleanly (including segment intersections -> 0f!)
        int stepA = Math.max(1, a.pts.size() / 16);
        int stepB = Math.max(1, b.pts.size() / 16);
        float minD = Float.MAX_VALUE;

        for (int i = 0; i < a.pts.size(); i += stepA) {
            float[] a1 = a.pts.get(i);
            float[] a2 = a.pts.get(Math.min(a.pts.size() - 1, i + stepA));
            for (int j = 0; j < b.pts.size(); j += stepB) {
                float[] b1 = b.pts.get(j);
                float[] b2 = b.pts.get(Math.min(b.pts.size() - 1, j + stepB));
                float d = segmentToSegmentDist(a1[0], a1[1], a2[0], a2[1], b1[0], b1[1], b2[0], b2[1]);
                if (d < minD) minD = d;
                if (minD < 1f) return minD;
            }
        }
        return minD;
    }

    private static float segmentToSegmentDist(
            float x1, float y1, float x2, float y2,
            float x3, float y3, float x4, float y4) {
        if (segmentsIntersect(x1, y1, x2, y2, x3, y3, x4, y4)) return 0f;
        float d1 = pointToSegmentDist(x1, y1, x3, y3, x4, y4);
        float d2 = pointToSegmentDist(x2, y2, x3, y3, x4, y4);
        float d3 = pointToSegmentDist(x3, y3, x1, y1, x2, y2);
        float d4 = pointToSegmentDist(x4, y4, x1, y1, x2, y2);
        return Math.min(Math.min(d1, d2), Math.min(d3, d4));
    }

    private static float pointToSegmentDist(float px, float py, float x1, float y1, float x2, float y2) {
        float vx = x2 - x1, vy = y2 - y1;
        float lenSq = vx * vx + vy * vy;
        if (lenSq < 1e-5f) return (float) Math.hypot(px - x1, py - y1);
        float t = Math.max(0f, Math.min(1f, ((px - x1) * vx + (py - y1) * vy) / lenSq));
        float projX = x1 + t * vx;
        float projY = y1 + t * vy;
        return (float) Math.hypot(px - projX, py - projY);
    }

    private static boolean segmentsIntersect(
            float x1, float y1, float x2, float y2,
            float x3, float y3, float x4, float y4) {
        float d1 = cross(x3, y3, x4, y4, x1, y1);
        float d2 = cross(x3, y3, x4, y4, x2, y2);
        float d3 = cross(x1, y1, x2, y2, x3, y3);
        float d4 = cross(x1, y1, x2, y2, x4, y4);
        return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0))
                && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0));
    }

    private static float cross(float ax, float ay, float bx, float by, float cx, float cy) {
        return (bx - ax) * (cy - ay) - (by - ay) * (cx - ax);
    }

    // ==================== WORD RECOGNITION & BEAM DICTIONARY ====================

    private List<String> recognizeWord(List<CharCluster> clusters) {
        if (clusters.isEmpty()) return Collections.emptyList();

        // Compute word vertical metrics
        float wordTop = Float.MAX_VALUE;
        float wordBottom = -Float.MAX_VALUE;
        float maxH = 1f;
        for (CharCluster c : clusters) {
            if (c.minY < wordTop) wordTop = c.minY;
            if (c.maxY > wordBottom) wordBottom = c.maxY;
            if (c.height() > maxH) maxH = c.height();
        }
        float wordSpanH = Math.max(24f, wordBottom - wordTop);

        StringBuilder rawBest = new StringBuilder();
        List<List<HandwritingRecognizer.Candidate>> allCharCands = new ArrayList<>();

        for (int i = 0; i < clusters.size(); i++) {
            CharCluster c = clusters.get(i);
            List<List<float[]>> strokePts = new ArrayList<>();
            for (RawStroke rs : c.strokes) strokePts.add(rs.pts);

            boolean isShortLower = clusters.size() > 1
                    && c.height() < maxH * 0.72f
                    && c.minY > wordTop + wordSpanH * 0.16f;
            boolean isTall = clusters.size() == 1 || c.height() >= maxH * 0.74f;
            boolean hasDescender = clusters.size() > 1 && c.maxY > wordBottom - wordSpanH * 0.05f
                    && c.minY > wordTop + wordSpanH * 0.12f && c.height() > maxH * 0.72f;

            HandwritingRecognizer.VerticalContext vctx = new HandwritingRecognizer.VerticalContext(
                    isTall, isShortLower, hasDescender, i == 0);

            List<HandwritingRecognizer.Candidate> cands = recognizer.recognize(strokePts, inputMode, vctx);
            if (cands.isEmpty()) continue;

            if (c.diacritic != null) {
                List<HandwritingRecognizer.Candidate> modified = new ArrayList<>();
                for (HandwritingRecognizer.Candidate cand : cands) {
                    char ch = HandwritingRecognizer.applyDiacritic(cand.character, c.diacritic);
                    modified.add(new HandwritingRecognizer.Candidate(ch, cand.score));
                }
                cands = modified;
            }
            allCharCands.add(cands);
            rawBest.append(cands.get(0).character);
        }

        String raw = rawBest.toString();
        if (raw.isEmpty()) return Collections.emptyList();

        Set<String> suggestions = new LinkedHashSet<>();

        if (inputMode != HandwritingRecognizer.InputMode.NUMBERS && clusters.size() >= 2) {
            // 1. Beam search over top-3 char candidates per letter -> pick lowest-score real Spanish word!
            List<String> beamHits = findRankedBeamDictionaryMatches(allCharCands);
            suggestions.addAll(beamHits);

            // 2. Fuzzy SpanishDictionary fallback on raw string (preserves TitleCase / UPPERCASE)
            if (suggestions.size() < 3) {
                List<String> fuzzy = dictionary.suggest(raw, 3);
                suggestions.addAll(fuzzy);
            }
        }

        // Always keep raw recognized text available as a fallback option
        suggestions.add(raw);

        // Single character: expose top-4 candidates
        if (clusters.size() == 1 && !allCharCands.isEmpty()) {
            for (HandwritingRecognizer.Candidate c : allCharCands.get(0)) {
                suggestions.add(String.valueOf(c.character));
                if (suggestions.size() >= 4) break;
            }
        }
        return new ArrayList<>(suggestions);
    }

    private List<String> findRankedBeamDictionaryMatches(List<List<HandwritingRecognizer.Candidate>> charCands) {
        if (charCands.isEmpty() || charCands.size() > 10) return Collections.emptyList();

        List<BeamItem> beam = new ArrayList<>();
        beam.add(new BeamItem("", 0f));

        for (List<HandwritingRecognizer.Candidate> cands : charCands) {
            List<BeamItem> next = new ArrayList<>();
            int limit = Math.min(3, cands.size());
            for (BeamItem item : beam) {
                for (int k = 0; k < limit; k++) {
                    HandwritingRecognizer.Candidate c = cands.get(k);
                    next.add(new BeamItem(item.text + c.character, item.score + c.score));
                }
            }
            Collections.sort(next, Comparator.comparingDouble(b -> b.score));
            beam = next.size() > 48 ? next.subList(0, 48) : next;
        }

        List<String> hits = new ArrayList<>();
        for (BeamItem b : beam) {
            if (dictionary.contains(b.text)) {
                // Preserve clean casing: only capitalize first letter if user wrote first char uppercase
                String formatted = cleanWordCase(b.text);
                if (!hits.contains(formatted)) {
                    hits.add(formatted);
                    if (hits.size() >= 3) break;
                }
            }
        }
        return hits;
    }

    private static String cleanWordCase(String w) {
        if (w.length() <= 1) return w;
        boolean firstUpper = Character.isUpperCase(w.charAt(0));
        int upperRest = 0;
        for (int i = 1; i < w.length(); i++) {
            if (Character.isUpperCase(w.charAt(i))) upperRest++;
        }
        if (firstUpper && upperRest == w.length() - 1) return w.toUpperCase();
        if (firstUpper) return Character.toUpperCase(w.charAt(0)) + w.substring(1).toLowerCase();
        return w.toLowerCase();
    }

    private static class BeamItem {
        final String text;
        final float score;

        BeamItem(String text, float score) {
            this.text = text;
            this.score = score;
        }
    }

    private static String classifyDiacritic(RawStroke mark) {
        float w = mark.width();
        float h = mark.height();
        if (w < 14f && h < 14f) return "DOT";
        if (w > h * 1.45f) return "TILDE";
        float[] first = mark.pts.get(0);
        float[] last = mark.pts.get(mark.pts.size() - 1);
        if (Math.abs(last[0] - first[0]) > 4f && Math.abs(last[1] - first[1]) > 4f) return "ACUTE";
        return "DOT";
    }
}
