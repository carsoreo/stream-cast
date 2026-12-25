package com.carsoreo.streamcast.link;

import org.json.JSONArray;
import org.json.JSONObject;

/** What the TV is doing. The phone waits for the next change, so the TV never has to call the phone. */
public final class TvState {

    /** Every field but the position: that one moves all the time and is no change. */
    private String state = "idle";
    private String id = "";
    private String title = "";
    private String error = "";
    private boolean live;
    private boolean relayed;
    private boolean away;
    private JSONArray choices = new JSONArray();
    private long durationMs = -1;
    private long version = 1;
    private int needNumber;
    private JSONObject need;

    private long positionMs;
    private long behindMs;

    /** A new link, or the same stream with a fresh one. */
    public synchronized void opened(Stream stream, boolean relayed) {
        if (!id.equals(stream.id)) choices = new JSONArray();
        id = stream.id;
        title = stream.title;
        this.relayed = relayed;
        away = false;
        error = "";
        need = null;
        state = "loading";
        changed();
    }

    /** @param state "loading", "playing" or "paused" */
    public synchronized void playing(String state, boolean live, long durationMs) {
        if (id.isEmpty() || !error.isEmpty() || away) return;
        if (this.state.equals(state) && this.live == live && this.durationMs == durationMs) return;
        this.state = state;
        this.live = live;
        this.durationMs = durationMs;
        changed();
    }

    /** What the viewer can choose; with the same as before nothing changes. */
    public synchronized void choices(JSONArray now) {
        if (id.isEmpty() || now.toString().equals(choices.toString())) return;
        choices = now;
        changed();
    }

    /** The app has left the screen and keeps the stream, paused where it is. */
    public synchronized void away() {
        if (id.isEmpty() || away) return;
        away = true;
        state = "paused";
        need = null;
        changed();
    }

    /** A new link while nobody watches: it is for later. */
    public synchronized void relayed(boolean relayed) {
        if (this.relayed == relayed) return;
        this.relayed = relayed;
        changed();
    }

    public synchronized void at(long positionMs, long behindMs) {
        this.positionMs = positionMs;
        this.behindMs = behindMs;
    }

    /** Asks the phone for a link that works. */
    public synchronized void needLink(int status, long playedMs) {
        if (id.isEmpty() || need != null) return;
        need = new JSONObject().put("number", ++needNumber).put("status", status).put("playedMs", playedMs);
        changed();
    }

    public synchronized boolean needsLink() {
        return need != null;
    }

    public synchronized void failed(String text) {
        state = "error";
        error = text;
        need = null;
        changed();
    }

    public synchronized void stopped() {
        state = "idle";
        id = title = error = "";
        live = relayed = away = false;
        choices = new JSONArray();
        durationMs = -1;
        positionMs = behindMs = 0;
        need = null;
        changed();
    }

    public synchronized boolean plays(String id) {
        return !this.id.isEmpty() && this.id.equals(id);
    }

    private void changed() {
        version++;
        notifyAll();
    }

    /** Returns at once when the caller has not seen this version, else at the next change or when the time is up. */
    public synchronized JSONObject after(long seen, long waitMs) {
        long until = System.nanoTime() + waitMs * 1_000_000;
        while (seen == version) {
            long left = (until - System.nanoTime()) / 1_000_000;
            if (left <= 0) break;
            try {
                wait(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return new JSONObject().put("version", version).put("state", state).put("id", id).put("title", title).put("error", error)
                .put("live", live).put("relayed", relayed).put("durationMs", durationMs).put("positionMs", positionMs)
                .put("behindMs", behindMs).put("away", away).put("choices", choices).put("need", need == null ? JSONObject.NULL : need);
    }
}
