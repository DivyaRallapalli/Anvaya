package com.anvaya.validation;

import java.util.regex.Pattern;

public final class TextPolicy {
    private static final String WHITE_SPACE = "[\\x{0009}-\\x{000D}\\x{0020}\\x{0085}\\x{00A0}\\x{1680}\\x{2000}-\\x{200A}\\x{2028}\\x{2029}\\x{202F}\\x{205F}\\x{3000}]";
    private static final Pattern TRIM = Pattern.compile("^" + WHITE_SPACE + "+|" + WHITE_SPACE + "+$");
    private static final String ATOM = "[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+";
    private static final Pattern LOCAL = Pattern.compile(ATOM + "(?:\\." + ATOM + ")*");
    private static final Pattern LABEL = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?");

    public static boolean supportedEmail(String value) {
        int at = value.lastIndexOf('@');
        if (value.length() > 254 || at < 1 || at > 64 || !LOCAL.matcher(value.substring(0, at)).matches()) {
            return false;
        }
        String domain = value.substring(at + 1);
        if (domain.length() > 253 || !domain.contains(".") || java.util.Arrays.stream(domain.split("\\.", -1))
                .anyMatch(label -> !LABEL.matcher(label).matches())) {
            return false;
        }
        return true;
    }

    public static String trim(String value) { return TRIM.matcher(value).replaceAll(""); }
    private TextPolicy() {}
}
