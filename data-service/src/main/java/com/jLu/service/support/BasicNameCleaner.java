package com.jLu.service.support;

// Implements: [REQ-06][AC-08] tasks.md T019 — 基础清洗器
// spec.md#术语表-基础清洗、plan.md#5.3 基础清洗与判重表
// 清洗规则：首尾空白、连续空白、英文大小写、全半角转换；不合并同义名称。
public final class BasicNameCleaner {

    private BasicNameCleaner() {
    }

    /**
     * 清洗单个字段值。
     * 规则：trim → 全角转半角 → 折叠连续空白 → 英文小写。
     * 不合并同义名称，不维护别名表（spec.md#术语表-基础清洗）。
     *
     * @param raw 原始值，可为 null
     * @return 清洗后的值，null 输入返回 null
     */
    public static String clean(String raw) {
        if (raw == null) {
            return null;
        }
        // 1. trim 首尾空白
        String s = raw.trim();
        if (s.isEmpty()) {
            return s;
        }
        // 2. 全角字符转半角（U+FF01..U+FF5E 映射到 ASCII 0x21..0x7E）
        s = fullWidthToHalfWidth(s);
        // 3. 折叠连续空白为单个半角空格（包括全角空格已在步骤 2 转为半角）
        s = s.replaceAll("\\s+", " ");
        // 4. 英文小写
        s = s.toLowerCase();
        return s;
    }

    /**
     * 全角英文字母/数字/标点 → 半角。
     * 映射范围：\uFF01..\uFF5E → \u0021..\u007E（偏移 -0xFEE0）。
     * 全角空格 U+3000 单独处理为半角空格 U+0020。
     */
    private static String fullWidthToHalfWidth(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u3000') {
                sb.append(' ');
            } else if (c >= '\uFF01' && c <= '\uFF5E') {
                sb.append((char) (c - 0xFEE0));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
