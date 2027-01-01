package io.github.juanluci.starling;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Pure policy. A record is advice only, never a source of package URLs. */
final class ModPolicy {
  static final String BUILD = "e8f7d1528fd3384287110e52b62f770e0bae0df6";
  static final int CONTENT = 4, LIVE = 3, PREVIOUS = 2, UNKNOWN = 1, FAILED = 0;
  final Map<String, Integer> records = new HashMap<>();

  ModPolicy() {}

  ModPolicy(Reader raw) throws IOException {
    BufferedReader input = new BufferedReader(raw);
    if (!BUILD.equals(input.readLine())) throw new IOException("Unexpected build");
    String row;
    while ((row = input.readLine()) != null) {
      if (row.length() == 65 && (row.startsWith("+") || row.startsWith("-")))
        records.put(row.substring(1), row.startsWith("+") ? PREVIOUS : FAILED);
    }
  }

  static final class Choice {
    final int index, status;
    final String version;

    Choice(int index, String version, int status) {
      this.index = index;
      this.version = version;
      this.status = status;
    }

    String label() {
      switch (status) {
        case CONTENT: return "内容模组 · 无需原生编译";
        case LIVE: return "已有适用的编译包";
        case PREVIOUS: return "曾编译通过，当前未确认";
        case FAILED: return "有编译失败记录";
        default: return "兼容性未知";
      }
    }
  }

  // The caller supplies the catalog order (newest first), with withdrawn builds removed.
  ArrayList<Choice> candidates(String payload) {
    return candidates(payload, false);
  }

  ArrayList<Choice> candidates(String payload, boolean content) {
    ArrayList<Choice> result = new ArrayList<>();
    String[] lines = payload.split("\n");
    for (int i = 1; i < lines.length; i++) {
      String[] parts = lines[i].split(" ");
      if (parts.length != 3 || parts[0].isEmpty() || !parts[1].matches("[a-fA-F0-9]{64}")
          || !("0".equals(parts[2]) || "1".equals(parts[2])))
        throw new IllegalArgumentException("Bad catalog row");
      int status = content ? CONTENT : "1".equals(parts[2]) ? LIVE
          : records.getOrDefault(parts[1].toLowerCase(java.util.Locale.ROOT), UNKNOWN);
      result.add(new Choice(i - 1, parts[0], status));
    }
    result.sort((a, b) -> Integer.compare(b.status, a.status));
    return result;
  }

  static String report(Collection<String> wanted, Set<String> ready, boolean published) {
    Set<String> missing = new LinkedHashSet<>(wanted);
    if (!published) {
      return "本次未生成可用组合，未计入上次的编译结果。\n\n本次请求\n"
          + String.join("、", missing) + "\n\n请查看原始错误。网络中断也可能导致编译未完成。";
    }
    Set<String> included = new LinkedHashSet<>(wanted);
    included.retainAll(ready);
    missing.removeAll(included);
    StringBuilder out = new StringBuilder();
    if (!missing.isEmpty()) {
      out.append("未就绪（").append(missing.size()).append("）\n")
          .append(String.join("、", missing)).append("\n\n");
    }
    out.append("已就绪（").append(included.size()).append("）\n")
        .append(included.isEmpty() ? "无" : String.join("、", included));
    return out.append("\n\n重启后仅尝试加载已就绪的模组，请在模组页确认加载结果。").toString();
  }
}
