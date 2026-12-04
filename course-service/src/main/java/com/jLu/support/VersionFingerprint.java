package com.jLu.support;

// Implements: [REQ-21][REQ-22] tasks.md T130/T132 — 版本令牌（自裁，沿用 T119 SkillTagController 既有裁决先例）
// course/skill_knowledge_point 无 version 列（db-design.md#ENTITY-20/22）且不改表结构：
// 版本令牌=行内容指纹（SHA-256 摘要前 16 位十六进制），他人修改后指纹失配 → 409 防覆盖（plan.md#3.3）。
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** 行内容指纹版本令牌。 */
public final class VersionFingerprint {

    private VersionFingerprint() {
    }

    /** 以指定行内容（按列顺序）计算指纹。 */
    public static String of(String... parts) {
        StringBuilder material = new StringBuilder();
        for (String part : parts) {
            if (material.length() > 0) {
                material.append('|');
            }
            material.append(part);
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(material.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder token = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                token.append(String.format("%02x", hash[i]));
            }
            return token.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
