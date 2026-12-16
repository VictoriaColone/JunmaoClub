package cn.normanclub.common;

import java.text.Normalizer;
import java.util.regex.Pattern;
import static cn.normanclub.common.ApiException.require;

/** Check public service copy and requests, without rewriting historical order records. */
public final class ServiceText {
    private ServiceText() {}
    private static final Pattern SEPARATORS = Pattern.compile("[\\s\\p{Z}\\p{P}\\p{Cf}]+");
    private static final Pattern DISCLAIMER = Pattern.compile("(?:严禁|禁止|拒绝|不接受|不提供|不接|不做|杜绝)(?:代练|代打)+");

    public static boolean allowed(String value) {
        if (value == null || value.isBlank()) return true;
        String compact = SEPARATORS.matcher(Normalizer.normalize(value, Normalizer.Form.NFKC)).replaceAll("");
        String text = DISCLAIMER.matcher(compact).replaceAll("");
        return !text.contains("代练") && !text.contains("代打") && !text.contains("打手");
    }

    public static void check(String... parts) {
        for (String part : parts) require(allowed(part), 400, "请使用组队或护航相关表述，严禁代练、代打。");
    }
}
