package dev.riffcraft.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/** 只够读旧版 riffcraft-client.toml 用的解析：[section]、key = "字符串" / 整数 / 小数，# 注释。 */
final class TomlLite {
    private TomlLite() {}

    static JsonObject parse(String text) {
        JsonObject root = new JsonObject();
        JsonObject section = root;
        for (String raw : text.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.startsWith("[") && line.endsWith("]")) {
                String name = line.substring(1, line.length() - 1).strip();
                section = new JsonObject();
                root.add(name, section);
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String key = line.substring(0, eq).strip();
            JsonPrimitive value = value(line.substring(eq + 1).strip());
            if (value != null) section.add(key, value);
        }
        return root;
    }

    private static JsonPrimitive value(String s) {
        if (s.startsWith("\"")) return quoted(s);
        int hash = s.indexOf('#');
        if (hash >= 0) s = s.substring(0, hash).strip();
        try {
            return new JsonPrimitive(Long.parseLong(s));
        } catch (NumberFormatException ignored) {
            // 不是整数：试小数
        }
        try {
            return new JsonPrimitive(Double.parseDouble(s));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static JsonPrimitive quoted(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') return new JsonPrimitive(out.toString());
            if (c != '\\' || i + 1 >= s.length()) { out.append(c); continue; }
            char n = s.charAt(++i);
            switch (n) {
                case 'n' -> out.append('\n');
                case 't' -> out.append('\t');
                case 'u', 'U' -> {
                    int len = n == 'u' ? 4 : 8;
                    int cp = -1;
                    if (i + len < s.length()) {
                        String hex = s.substring(i + 1, i + 1 + len);
                        char first = hex.charAt(0);
                        // Integer.parseInt 会放过前导 + / -，TOML 的 unicode 转义只允许纯十六进制数字
                        if (first != '+' && first != '-') {
                            try {
                                cp = Integer.parseInt(hex, 16);
                            } catch (NumberFormatException ignored) {
                                cp = -1;
                            }
                        }
                    }
                    if (cp >= 0 && Character.isValidCodePoint(cp)) {
                        out.append(Character.toChars(cp));
                        i += len;
                    } else {
                        out.append('\\').append(n);   // 坏转义：原样保留，不影响其他键
                    }
                }
                default -> out.append(n);
            }
        }
        return null;  // 没有结尾引号
    }
}
