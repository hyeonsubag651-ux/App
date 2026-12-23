package com.example.stick; // 내 프로젝트의 package 줄로 바꾸세요

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.provider.MediaStore;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    // 0골반 1가슴 2목 3머리 4,5왼팔 6,7오른팔 8,9왼다리 10,11오른다리
    static final int[] PARENT = {-1, 0, 1, 2, 2, 4, 2, 6, 0, 8, 0, 10};
    static final float[] BASE = {
        0,0, 0,-35, 0,-70, 0,-95,
        -28,-45, -45,-12, 28,-45, 45,-12,
        -18,45, -28,90, 18,45, 28,90};

    // 소품 모양: 선마다 점 {뼈 번호, 뼈 기준 x, 뼈 기준 y}
    static class Shape {
        int[] parent;
        ArrayList<ArrayList<float[]>> strokes = new ArrayList<>();
    }

    static class Obj {
        int id, color = Color.BLACK;
        float[] p;      // 관절 좌표
        Shape shape;    // null이면 사람
        int[] parents() { return shape == null ? PARENT : shape.parent; }
        Obj copy() {
            Obj o = new Obj();
            o.id = id; o.color = color; o.p = p.clone(); o.shape = shape;
            return o;
        }
    }

    ArrayList<ArrayList<Obj>> frames = new ArrayList<>();
    int cur = 0, fps = 8, nextId = 1;
    int mode = 0; // 0 포즈, 1 소품 그리기, 2 뼈 넣기
    int drawColor = Color.BLACK;
    boolean playing = false, exporting = false;
    float d;
    Stage stage;
    TextView info;
    Button playBtn, propBtn;
    final Handler handler = new Handler();

    final Runnable tick = new Runnable() {
        public void run() {
            cur = (cur + 1) % frames.size();
            refresh();
            handler.postDelayed(this, 1000 / fps);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        setTheme(android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(b);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        d = getResources().getDisplayMetrics().density;
        load();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        LinearLayout bar = new LinearLayout(this);

        info = new TextView(this);
        info.setPadding(20, 0, 20, 0);
        bar.addView(info);

        button(bar, "◀", () -> { stop(); cur = Math.max(0, cur - 1); });
        button(bar, "▶", () -> { stop(); cur = Math.min(frames.size() - 1, cur + 1); });
        button(bar, "+프레임", () -> {
            stop();
            ArrayList<Obj> next = copy(frames.get(cur));
            frames.add(++cur, next);
        });
        button(bar, "프레임 삭제", () -> {
            stop();
            if (frames.size() > 1) {
                frames.remove(cur);
                cur = Math.min(cur, frames.size() - 1);
            }
        });
        playBtn = button(bar, "재생", () -> {
            if (playing) stop();
            else {
                playing = true;
                playBtn.setText("정지");
                handler.post(tick);
            }
        });
        button(bar, "속도", () -> fps = fps >= 24 ? 4 : fps == 12 ? 24 : fps == 8 ? 12 : 8);
        button(bar, "+사람", () -> { stop(); stage.addFigure(); });
        propBtn = tool(bar, "소품 그리기", () -> {
            stop();
            if (mode == 0) {
                stage.startProp();
                setMode(1);
                toast("소품을 그리세요");
            } else if (mode == 1) {
                if (stage.strokes.isEmpty()) toast("먼저 그려주세요");
                else {
                    setMode(2);
                    toast("드래그로 기반 뼈를 넣고, 관절에서 끌어 뼈를 추가하세요");
                }
            } else {
                stage.finishProp();
                setMode(0);
            }
        });
        tool(bar, "취소", () -> setMode(0));
        tool(bar, "색", this::pickColor);
        button(bar, "선택 삭제", () -> {
            stop();
            Obj o = selected();
            if (o != null) frames.get(cur).remove(o);
            stage.selected = 0;
        });
        button(bar, "저장", () -> {
            save();
            toast("저장했어요");
        });
        button(bar, "영상 내보내기", this::export);

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.addView(bar);
        root.addView(scroll);
        stage = new Stage(this);
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        refresh();
    }

    // 소품 작업 중에도 눌리는 버튼
    Button tool(LinearLayout bar, String text, Runnable action) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setOnClickListener(v -> { action.run(); refresh(); });
        bar.addView(btn);
        return btn;
    }

    // 소품 작업 중에는 막히는 버튼
    Button button(LinearLayout bar, String text, Runnable action) {
        return tool(bar, text, () -> {
            if (mode == 0) action.run();
            else toast("소품을 완성하거나 취소해주세요");
        });
    }

    void setMode(int m) {
        mode = m;
        propBtn.setText(m == 0 ? "소품 그리기" : m == 1 ? "다음: 뼈 넣기" : "소품 완성");
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    Obj selected() {
        ArrayList<Obj> f = frames.get(cur);
        return f.isEmpty() ? null : f.get(Math.min(stage.selected, f.size() - 1));
    }

    void pickColor() {
        stop();
        Obj target = mode == 0 ? selected() : null;
        if (mode == 0 && target == null) return;
        int start = target != null ? target.color : drawColor;
        int[] rgb = {Color.red(start), Color.green(start), Color.blue(start)};

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 0);
        View preview = new View(this);
        preview.setBackgroundColor(start);
        box.addView(preview, -1, (int) (40 * d));
        String[] names = {"빨강", "초록", "파랑"};
        for (int i = 0; i < 3; i++) {
            final int n = i;
            TextView t = new TextView(this);
            t.setText(names[i]);
            box.addView(t);
            SeekBar s = new SeekBar(this);
            s.setMax(255);
            s.setProgress(rgb[i]);
            s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar bar, int v, boolean user) {
                    rgb[n] = v;
                    preview.setBackgroundColor(Color.rgb(rgb[0], rgb[1], rgb[2]));
                }
                public void onStartTrackingTouch(SeekBar bar) {}
                public void onStopTrackingTouch(SeekBar bar) {}
            });
            box.addView(s);
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        new AlertDialog.Builder(this).setTitle("색 고르기").setView(sv)
            .setPositiveButton("확인", (dialog, w) -> {
                int c = Color.rgb(rgb[0], rgb[1], rgb[2]);
                if (target == null) drawColor = c;
                else for (ArrayList<Obj> f : frames) // 모든 프레임의 같은 대상에 적용
                    for (Obj o : f) if (o.id == target.id) o.color = c;
                stage.invalidate();
            })
            .setNegativeButton("취소", null).show();
    }

    void stop() {
        playing = false;
        handler.removeCallbacks(tick);
        if (playBtn != null) playBtn.setText("재생");
    }

    void refresh() {
        info.setText((cur + 1) + "/" + frames.size() + "  " + fps + "fps");
        stage.invalidate();
    }

    static ArrayList<Obj> copy(ArrayList<Obj> src) {
        ArrayList<Obj> out = new ArrayList<>();
        for (Obj o : src) out.add(o.copy());
        return out;
    }

    static float[] world(float[] p, int[] parent, float[] pt) {
        int b = (int) pt[0], a = parent[b];
        double t = Math.atan2(p[b*2+1] - p[a*2+1], p[b*2] - p[a*2]);
        float cos = (float) Math.cos(t), sin = (float) Math.sin(t);
        return new float[]{p[a*2] + pt[1] * cos - pt[2] * sin, p[a*2+1] + pt[1] * sin + pt[2] * cos};
    }

    void figure(Canvas c, Paint paint, Obj o, int color) {
        float[] p = o.p;
        paint.setColor(color);
        paint.setStrokeWidth(7 * d);
        paint.setStyle(Paint.Style.STROKE);
        if (o.shape != null) {
            for (ArrayList<float[]> s : o.shape.strokes) {
                float[] last = world(p, o.shape.parent, s.get(0));
                c.drawLine(last[0], last[1], last[0] + 0.1f, last[1], paint);
                for (float[] pt : s) {
                    float[] now = world(p, o.shape.parent, pt);
                    c.drawLine(last[0], last[1], now[0], now[1], paint);
                    last = now;
                }
            }
            return;
        }
        for (int i = 1; i < 12; i++) {
            int a = PARENT[i];
            if (i != 3) c.drawLine(p[a*2], p[a*2+1], p[i*2], p[i*2+1], paint);
        }
        float r = (float) Math.hypot(p[6] - p[4], p[7] - p[5]);
        paint.setStyle(Paint.Style.FILL);
        c.drawCircle(p[6], p[7], r * 0.7f, paint);
    }

    // ───── 영상 내보내기 ─────
    void export() {
        stop();
        if (exporting) return;
        if (Build.VERSION.SDK_INT < 23) { toast("안드로이드 6 이상만 가능해요"); return; }
        exporting = true;
        toast("영상 만드는 중...");
        ArrayList<ArrayList<Obj>> snap = new ArrayList<>();
        for (ArrayList<Obj> f : frames) snap.add(copy(f));
        final int rate = fps, w = stage.getWidth(), h = stage.getHeight();
        new Thread(() -> {
            String msg;
            try {
                msg = encode(snap, rate, w, h);
            } catch (Exception e) {
                msg = "내보내기 실패: " + e.getMessage();
            }
            final String result = msg;
            runOnUiThread(() -> {
                exporting = false;
                Toast.makeText(this, result, Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    String encode(ArrayList<ArrayList<Obj>> snap, int rate, int w, int h) throws Exception {
        float s = Math.min(1f, 1280f / Math.max(w, h));
        int vw = (int) (w * s) / 16 * 16, vh = (int) (h * s) / 16 * 16;
        String name = "stick_" + System.currentTimeMillis() + ".mp4";
        File file = new File(Build.VERSION.SDK_INT >= 29
            ? getCacheDir() : getExternalFilesDir(Environment.DIRECTORY_MOVIES), name);

        MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", vw, vh);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 4000000);
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, rate);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        MediaCodec enc = MediaCodec.createEncoderByType("video/avc");
        MediaMuxer mux = null;
        try {
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            Surface surface = enc.createInputSurface();
            enc.start();
            mux = new MediaMuxer(file.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setStrokeCap(Paint.Cap.ROUND);
            int[] state = {-1, 0}; // 트랙, 쓴 프레임 수
            for (ArrayList<Obj> f : snap) {
                Canvas c = surface.lockHardwareCanvas();
                c.drawColor(Color.WHITE);
                c.scale((float) vw / w, (float) vh / h);
                for (Obj o : f) figure(c, paint, o, o.color);
                surface.unlockCanvasAndPost(c);
                drain(enc, mux, state, rate, false);
            }
            enc.signalEndOfInputStream();
            drain(enc, mux, state, rate, true);
            mux.stop();
            surface.release();
        } finally {
            enc.release();
            if (mux != null) mux.release();
        }

        if (Build.VERSION.SDK_INT < 29) return "저장됨: " + file.getPath();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/Stick");
        Uri uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
            Files.copy(file.toPath(), out);
        }
        file.delete();
        return "갤러리 Movies/Stick에 저장했어요";
    }

    void drain(MediaCodec enc, MediaMuxer mux, int[] state, int rate, boolean end) {
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        int waits = 0;
        while (true) {
            int i = enc.dequeueOutputBuffer(bi, 10000);
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!end || ++waits > 500) break;
            } else if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                state[0] = mux.addTrack(enc.getOutputFormat());
                mux.start();
            } else if (i >= 0) {
                if (bi.size > 0 && (bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    bi.presentationTimeUs = state[1]++ * 1000000L / rate;
                    mux.writeSampleData(state[0], enc.getOutputBuffer(i), bi);
                }
                enc.releaseOutputBuffer(i, false);
                if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
        }
    }

    // ───── 저장 / 불러오기 ─────
    void save() {
        try {
            JSONObject shapes = new JSONObject();
            JSONArray all = new JSONArray();
            for (ArrayList<Obj> f : frames) {
                JSONArray fa = new JSONArray();
                for (Obj o : f) {
                    JSONArray p = new JSONArray();
                    for (float v : o.p) p.put((double) v);
                    fa.put(new JSONObject().put("id", o.id).put("c", o.color).put("p", p));
                    if (o.shape != null && !shapes.has("" + o.id)) {
                        JSONArray parent = new JSONArray();
                        for (int v : o.shape.parent) parent.put(v);
                        JSONArray strokes = new JSONArray();
                        for (ArrayList<float[]> st : o.shape.strokes) {
                            JSONArray sa = new JSONArray();
                            for (float[] pt : st)
                                for (float v : pt) sa.put((double) v);
                            strokes.put(sa);
                        }
                        shapes.put("" + o.id, new JSONObject().put("parent", parent).put("strokes", strokes));
                    }
                }
                all.put(fa);
            }
            String json = new JSONObject().put("next", nextId).put("shapes", shapes).put("frames", all).toString();
            getPreferences(MODE_PRIVATE).edit().putString("anim", json).apply();
        } catch (Exception e) {
            toast("저장 실패");
        }
    }

    void load() {
        frames.clear();
        String s = getPreferences(MODE_PRIVATE).getString("anim", "");
        try {
            if (s.startsWith("{")) loadJson(new JSONObject(s));
            else loadOld(s);
        } catch (Exception e) {
            frames.clear();
        }
        if (frames.isEmpty()) frames.add(new ArrayList<>());
    }

    void loadJson(JSONObject root) throws Exception {
        nextId = root.getInt("next");
        JSONObject sj = root.getJSONObject("shapes");
        HashMap<Integer, Shape> map = new HashMap<>();
        JSONArray all = root.getJSONArray("frames");
        for (int i = 0; i < all.length(); i++) {
            JSONArray fa = all.getJSONArray(i);
            ArrayList<Obj> f = new ArrayList<>();
            for (int j = 0; j < fa.length(); j++) {
                JSONObject j2 = fa.getJSONObject(j);
                Obj o = new Obj();
                o.id = j2.getInt("id");
                o.color = j2.getInt("c");
                JSONArray p = j2.getJSONArray("p");
                o.p = new float[p.length()];
                for (int k = 0; k < p.length(); k++) o.p[k] = (float) p.getDouble(k);
                if (sj.has("" + o.id)) {
                    Shape sh = map.get(o.id);
                    if (sh == null) {
                        sh = new Shape();
                        JSONObject x = sj.getJSONObject("" + o.id);
                        JSONArray parent = x.getJSONArray("parent"), strokes = x.getJSONArray("strokes");
                        sh.parent = new int[parent.length()];
                        for (int k = 0; k < parent.length(); k++) sh.parent[k] = parent.getInt(k);
                        for (int k = 0; k < strokes.length(); k++) {
                            JSONArray sa = strokes.getJSONArray(k);
                            ArrayList<float[]> st = new ArrayList<>();
                            for (int m = 0; m < sa.length(); m += 3)
                                st.add(new float[]{(float) sa.getDouble(m), (float) sa.getDouble(m + 1), (float) sa.getDouble(m + 2)});
                            sh.strokes.add(st);
                        }
                        map.put(o.id, sh);
                    }
                    o.shape = sh;
                }
                f.add(o);
            }
            frames.add(f);
        }
    }

    // 이전 버전에서 저장한 작품 불러오기
    void loadOld(String s) {
        for (String fs : s.split("\\|", -1)) {
            ArrayList<Obj> f = new ArrayList<>();
            if (!fs.isEmpty()) {
                for (String ps : fs.split(";")) {
                    String[] v = ps.split(",");
                    Obj o = new Obj();
                    o.id = f.size() + 1;
                    o.p = new float[BASE.length];
                    for (int k = 0; k < o.p.length; k++) o.p[k] = Float.parseFloat(v[k]);
                    f.add(o);
                }
            }
            nextId = Math.max(nextId, f.size() + 1);
            frames.add(f);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        stop();
        save();
    }

    class Stage extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        int selected = 0, joint = -1;
        float lastX, lastY;

        // 만드는 중인 소품
        ArrayList<ArrayList<float[]>> strokes = new ArrayList<>(); // 화면 좌표
        ArrayList<float[]> joints = new ArrayList<>();
        ArrayList<Integer> parents = new ArrayList<>();
        int from = -1;
        float[] start, end;

        Stage(Context c) {
            super(c);
            setBackgroundColor(Color.WHITE);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            if (frames.size() == 1 && frames.get(0).isEmpty()) addFigure();
        }

        void addFigure() {
            ArrayList<Obj> f = frames.get(cur);
            float cx = getWidth() / 2f + f.size() % 5 * 40 * d;
            float cy = getHeight() / 2f;
            float scale = d * 0.9f;
            Obj o = new Obj();
            o.id = nextId++;
            o.p = new float[BASE.length];
            for (int i = 0; i < o.p.length; i += 2) {
                o.p[i] = cx + BASE[i] * scale;
                o.p[i + 1] = cy + BASE[i + 1] * scale;
            }
            f.add(o);
            selected = f.size() - 1;
            invalidate();
        }

        void startProp() {
            strokes.clear();
            joints.clear();
            parents.clear();
            start = end = null;
        }

        void addBone(float[] a, float[] b) {
            if (joints.isEmpty()) {
                joints.add(a);
                parents.add(-1);
                from = 0;
            }
            joints.add(b);
            parents.add(from);
        }

        void finishProp() {
            if (joints.isEmpty()) { // 뼈를 안 넣으면 자동으로 1개
                float minX = 1e9f, maxX = -1e9f, minY = 1e9f, maxY = -1e9f;
                for (ArrayList<float[]> s : strokes)
                    for (float[] q : s) {
                        minX = Math.min(minX, q[0]); maxX = Math.max(maxX, q[0]);
                        minY = Math.min(minY, q[1]); maxY = Math.max(maxY, q[1]);
                    }
                float mx = (minX + maxX) / 2;
                addBone(new float[]{mx, maxY}, new float[]{mx, Math.min(minY, maxY - 30 * d)});
            }
            Shape sh = new Shape();
            sh.parent = new int[joints.size()];
            Obj o = new Obj();
            o.p = new float[joints.size() * 2];
            for (int i = 0; i < joints.size(); i++) {
                sh.parent[i] = parents.get(i);
                o.p[i*2] = joints.get(i)[0];
                o.p[i*2+1] = joints.get(i)[1];
            }
            // 각 점을 가장 가까운 뼈에 붙임
            for (ArrayList<float[]> s : strokes) {
                ArrayList<float[]> out = new ArrayList<>();
                for (float[] q : s) {
                    int bone = 1;
                    float best = Float.MAX_VALUE;
                    for (int b = 1; b < joints.size(); b++) {
                        float[] a = joints.get(sh.parent[b]), e = joints.get(b);
                        float vx = e[0] - a[0], vy = e[1] - a[1];
                        float t = Math.max(0, Math.min(1, ((q[0]-a[0])*vx + (q[1]-a[1])*vy) / (vx*vx + vy*vy)));
                        float dist = (float) Math.hypot(q[0] - a[0] - vx*t, q[1] - a[1] - vy*t);
                        if (dist < best) { best = dist; bone = b; }
                    }
                    float[] a = joints.get(sh.parent[bone]), e = joints.get(bone);
                    double t = Math.atan2(e[1] - a[1], e[0] - a[0]);
                    float cos = (float) Math.cos(t), sin = (float) Math.sin(t);
                    float dx = q[0] - a[0], dy = q[1] - a[1];
                    out.add(new float[]{bone, dx*cos + dy*sin, -dx*sin + dy*cos});
                }
                sh.strokes.add(out);
            }
            o.shape = sh;
            o.id = nextId++;
            o.color = drawColor;
            frames.get(cur).add(o);
            selected = frames.get(cur).size() - 1;
        }

        @Override
        protected void onDraw(Canvas c) {
            if (!playing && mode == 0 && cur > 0)
                for (Obj o : frames.get(cur - 1)) figure(c, paint, o, (o.color & 0x00FFFFFF) | 0x33000000);
            ArrayList<Obj> f = frames.get(cur);
            for (Obj o : f) figure(c, paint, o, o.color);
            paint.setStyle(Paint.Style.FILL);
            if (mode == 0) {
                if (!playing)
                    for (Obj o : f)
                        for (int i = 0; i < o.p.length / 2; i++) {
                            paint.setColor(i == 0 ? 0xFFFF9800 : 0xFFE53935);
                            c.drawCircle(o.p[i*2], o.p[i*2+1], (o == selected() && i == 0 ? 7 : 4) * d, paint);
                        }
                return;
            }
            paint.setColor(drawColor);
            paint.setStrokeWidth(7 * d);
            for (ArrayList<float[]> s : strokes) {
                float[] last = s.get(0);
                c.drawCircle(last[0], last[1], 3.5f * d, paint);
                for (float[] q : s) {
                    c.drawLine(last[0], last[1], q[0], q[1], paint);
                    last = q;
                }
            }
            if (mode != 2) return;
            paint.setColor(0xFF2196F3);
            paint.setStrokeWidth(3 * d);
            for (int i = 1; i < joints.size(); i++) {
                float[] a = joints.get(parents.get(i)), b = joints.get(i);
                c.drawLine(a[0], a[1], b[0], b[1], paint);
            }
            if (start != null && end != null) c.drawLine(start[0], start[1], end[0], end[1], paint);
            for (int i = 0; i < joints.size(); i++) {
                paint.setColor(i == 0 ? 0xFFFF9800 : 0xFF2196F3);
                c.drawCircle(joints.get(i)[0], joints.get(i)[1], 6 * d, paint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (playing) return true;
            float x = e.getX(), y = e.getY();
            int act = e.getActionMasked();
            if (mode == 1) {
                if (act == MotionEvent.ACTION_DOWN) {
                    strokes.add(new ArrayList<>());
                    strokes.get(strokes.size() - 1).add(new float[]{x, y});
                } else if (act == MotionEvent.ACTION_MOVE && !strokes.isEmpty()) {
                    ArrayList<float[]> s = strokes.get(strokes.size() - 1);
                    float[] l = s.get(s.size() - 1);
                    int n = (int) (Math.hypot(x - l[0], y - l[1]) / (4 * d));
                    for (int i = 1; i <= n; i++) // 촘촘하게 점 채우기
                        s.add(new float[]{l[0] + (x - l[0]) * i / n, l[1] + (y - l[1]) * i / n});
                }
                invalidate();
                return true;
            }
            if (mode == 2) {
                if (act == MotionEvent.ACTION_DOWN) {
                    start = end = null;
                    if (joints.isEmpty()) start = new float[]{x, y};
                    else {
                        float best = 30 * d;
                        for (int i = 0; i < joints.size(); i++) {
                            float dist = (float) Math.hypot(x - joints.get(i)[0], y - joints.get(i)[1]);
                            if (dist < best) { best = dist; from = i; start = joints.get(i); }
                        }
                    }
                } else if (act == MotionEvent.ACTION_MOVE && start != null) {
                    end = new float[]{x, y};
                } else if (act == MotionEvent.ACTION_UP) {
                    if (start != null && end != null && Math.hypot(x - start[0], y - start[1]) > 15 * d)
                        addBone(start, end);
                    start = end = null;
                }
                invalidate();
                return true;
            }
            ArrayList<Obj> f = frames.get(cur);
            if (act == MotionEvent.ACTION_DOWN) {
                joint = -1;
                float best = 30 * d;
                for (int n = 0; n < f.size(); n++) {
                    float[] p = f.get(n).p;
                    for (int i = 0; i < p.length / 2; i++) {
                        float dist = (float) Math.hypot(x - p[i*2], y - p[i*2+1]);
                        if (dist < best) {
                            best = dist;
                            selected = n;
                            joint = i;
                        }
                    }
                }
                invalidate();
            } else if (act == MotionEvent.ACTION_MOVE && joint >= 0) {
                float[] p = f.get(selected).p;
                if (joint == 0) {
                    for (int i = 0; i < p.length; i += 2) {
                        p[i] += x - lastX;
                        p[i + 1] += y - lastY;
                    }
                } else {
                    rotate(p, f.get(selected).parents(), joint, x, y);
                }
                invalidate();
            }
            lastX = x;
            lastY = y;
            return true;
        }

        // 뼈 길이는 유지하고, 부모 관절을 중심으로 하위 관절까지 회전
        void rotate(float[] p, int[] parent, int j, float x, float y) {
            int a = parent[j];
            float ox = p[a*2], oy = p[a*2+1];
            double turn = Math.atan2(y - oy, x - ox) - Math.atan2(p[j*2+1] - oy, p[j*2] - ox);
            float cos = (float) Math.cos(turn), sin = (float) Math.sin(turn);
            boolean[] moving = new boolean[parent.length];
            for (int i = j; i < parent.length; i++) {
                moving[i] = i == j || (parent[i] >= 0 && moving[parent[i]]);
                if (!moving[i]) continue;
                float dx = p[i*2] - ox, dy = p[i*2+1] - oy;
                p[i*2] = ox + dx * cos - dy * sin;
                p[i*2+1] = oy + dx * sin + dy * cos;
            }
        }
    }
}
