package cn.pbstar.listenstock;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.function.Predicate;
import org.json.JSONArray;
import org.json.JSONObject;

final class AlertQueue {
    private final Deque<Line> queue = new ArrayDeque<>();
    private int round;

    static final class Line {
        final JSONObject message, item;
        final int round;
        final double move;

        Line(JSONObject message, JSONObject item, int round) {
            this.message = message;
            this.item = item;
            this.round = round;
            move = message.optDouble("move", 0);
        }

        boolean expired(long now) {
            String type = message.optString("type");
            if ("alarm".equals(type)) return false;
            long lifetime = "timed".equals(type) ? 60_000L : 30_000L;
            return now - message.optLong("time") > lifetime;
        }

        boolean supersededBy(Line other) {
            String type = message.optString("type");
            if (!type.equals(other.message.optString("type"))) return false;
            if (!item.optString("code").equals(other.item.optString("code"))) return false;
            return "large".equals(type) || "lock".equals(type) || sameMove(other);
        }

        boolean sameMove(Line other) {
            return move * other.move > 0
                    && message.optString("group").equals(other.message.optString("group"));
        }
    }

    void add(JSONArray messages) {
        round++;
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message.has("items")) enqueueReport(message);
            else enqueueAlert(message);
        }
    }

    private void enqueueAlert(JSONObject message) {
        Line latest = new Line(message, message, round);
        queue.removeIf(line -> line.supersededBy(latest));
        queue.addLast(latest);
    }

    private void enqueueReport(JSONObject message) {
        // 每期排名和标的都可能变化，整组替换尚未播出的旧快照。
        String group = message.optString("group");
        queue.removeIf(line -> line.message.has("items") && group.equals(line.message.optString("group")));
        JSONArray items = message.optJSONArray("items");
        for (int i = 0; i < items.length(); i++) {
            queue.addLast(new Line(message, items.optJSONObject(i), round));
        }
    }

    void removeIf(Predicate<Line> disabled) { queue.removeIf(disabled); }
    void clear() { queue.clear(); }
    boolean isEmpty() { return queue.isEmpty(); }

    List<Line> take() {
        // 价格闹钟排在待播队列前面，不打断当前句，同类闹钟保持先后顺序。
        Line first = queue.stream().filter(line -> "alarm".equals(line.message.optString("type")))
                .findFirst().orElse(queue.getFirst());
        queue.remove(first);
        return take(first);
    }

    // 等到出队再合并，关闭监控或移除自选后，数量和排名仍与待播标的一致。
    private List<Line> take(Line first) {
        if (first.move == 0) return Collections.singletonList(first);
        List<Line> group = new ArrayList<>();
        group.add(first);
        for (Line line : queue) {
            if (first.sameMove(line)) group.add(line);
        }
        if (group.size() == 1) return group;
        queue.removeIf(first::sameMove);
        group.sort(Comparator.comparingDouble(line -> -Math.abs(line.move)));
        return group;
    }

    void retry(List<Line> playing) {
        // 中断时同标的可能已有更新，不能让旧内容覆盖新行情。
        for (int i = playing.size() - 1; i >= 0; i--) {
            Line line = playing.get(i);
            if (line.message.has("items") && queue.stream().anyMatch(other ->
                    other.round > line.round && other.message.has("items")
                    && other.message.optString("group").equals(line.message.optString("group")))) continue;
            if (queue.stream().noneMatch(line::supersededBy)) queue.addFirst(line);
        }
    }
}
