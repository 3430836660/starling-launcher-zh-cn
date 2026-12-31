package io.github.juanluci.starling;

import java.io.FileReader;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class ProbeModPolicy {
  static void check(boolean test) {
    if (!test) throw new AssertionError();
  }

  public static void main(String[] args) throws Exception {
    ModPolicy policy;
    try (FileReader input = new FileReader("android/store-093.txt")) {
      policy = new ModPolicy(input);
    }
    String bad = "6b88d08bfa75cd1f20014eea370b66800cf75f605b36aea16ac2c37df916ed78";
    String older = String.join("", Collections.nCopies(64,"c"));
    String test = "test\n3.0 " + bad + " 0\n2.0 " + older + " 1\n1.0 " + older + " 0";
    List<ModPolicy.Choice> options = policy.candidates(test);
    check(options.get(0).index == 1 && options.get(0).status == ModPolicy.LIVE);
    check(options.get(1).index == 2 && options.get(1).status == ModPolicy.UNKNOWN);
    check(options.get(2).index == 0 && options.get(2).status == ModPolicy.FAILED);
    check(policy.candidates("a\n0.5.4 " + bad + " 1").get(0).status == ModPolicy.LIVE);
    String good = policy.records.entrySet().stream().filter(e -> e.getValue() == ModPolicy.PREVIOUS)
        .findFirst().get().getKey();
    options = policy.candidates("test\n3.0 " + older + " 0\n2.0 " + good + " 0");
    check(options.get(0).index == 1 && options.get(0).status == ModPolicy.PREVIOUS);
    String report = ModPolicy.report(Arrays.asList("a", "b"), Collections.singleton("b"), true);
    check(report.contains("未就绪（1）\na") && report.contains("已就绪（1）\nb"));
    check(!ModPolicy.report(Collections.singleton("a"), Collections.singleton("a"), false)
           .contains("已就绪"));
    check(!ModPolicy.report(Collections.singleton("a"), Collections.singleton("a"), true)
           .contains("未就绪"));
    System.out.println("Mod selection and reports OK");
  }
}
