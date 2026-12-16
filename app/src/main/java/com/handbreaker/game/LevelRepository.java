package com.handbreaker.game;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Reads assets/levels.json, which tools/extract_levels.py generates from the PDF. */
final class LevelRepository {
    static List<Level> load(Context ctx) {
        try (InputStream in = ctx.getAssets().open("levels.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            JSONArray all = new JSONArray(out.toString("UTF-8"));
            List<Level> levels = new ArrayList<>();
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.getJSONObject(i);
                JSONArray g = o.getJSONArray("grid"), k = o.getJSONArray("capsules");
                String[] grid = new String[g.length()];
                for (int r = 0; r < grid.length; r++) grid[r] = g.getString(r);
                int[][] caps = new int[k.length()][];
                for (int j = 0; j < caps.length; j++)
                    caps[j] = new int[]{k.getJSONArray(j).getInt(0), k.getJSONArray(j).getInt(1)};
                levels.add(new Level(o.getInt("level"), o.getInt("yOffset"), grid, caps));
            }
            return levels;
        } catch (Exception e) {
            throw new IllegalStateException("levels.json is unreadable", e);
        }
    }
}
