package com.fr.plugin.frmcp;

import com.fr.decision.webservice.v10.login.LoginService;
import com.fr.decision.webservice.v10.login.validity.LoginValidityType;
import com.fr.security.TokenProcessorManager;
import com.fr.stable.StringUtils;

import javax.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * X-API-Key 认证：请求头 X-API-Key → SHA-256 → {@link McpKeyStore} 查属主 →
 * JVM 内 {@link LoginService#generateAndStoreToken(String, String, int)} 铸平台 token →
 * 缓存复用。token 用 REMEMBER_PASSWORD 档（14 天）、terminal 用 OTHER（不与用户
 * 浏览器会话竞争）；缓存条目超半衰期（7 天）后重铸轮换。
 */
public class McpKeyAuthenticator {

    /** 缓存条目重铸阈值（14 天一半）：老于此值下次调用重铸新 token */
    private static final long REMINT_AFTER_MS = 7L * 24 * 3600 * 1000;
    /** 铸造用 terminal 档：不与用户浏览器会话竞争 */
    private static final String TERMINAL_OTHER = "OTHER";
    /** 生成 key 的随机字节数（256 bit） */
    private static final int KEY_RANDOM_BYTES = 32;

    private static final SecureRandom RANDOM = new SecureRandom();
    /** hash → 已铸 token（token 本体只驻内存不落库） */
    private static final Map<String, MintedToken> TOKEN_CACHE = new ConcurrentHashMap<>();

    private static final class MintedToken {
        final String token;
        final long mintedAt;

        MintedToken(String token, long mintedAt) {
            this.token = token;
            this.mintedAt = mintedAt;
        }
    }

    private McpKeyAuthenticator() {
    }

    /**
     * 请求凭据解析入口：X-API-Key 命中返回属主的有效平台 token；
     * 无 X-API-Key 或 key 无效返回 null（调用方各自处理）。
     */
    public static String resolveApiKey(HttpServletRequest req) {
        String apiKey = req.getHeader("X-API-Key");
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return null;
        }
        return tokenFor(apiKey.trim());
    }

    /**
     * key → 平台 token。未知 key/属主已删/铸造失败均返回 null。
     * 成功顺带节流刷新 lastUsed（McpKeyStore 内部 60s 节流）。
     */
    public static String tokenFor(String apiKey) {
        String hash = sha256Hex(apiKey);
        if (hash == null) {
            return null;
        }
        McpKeyStore store = McpKeyStore.getInstance();
        String username = store.usernameOf(hash);
        if (username == null) {
            return null;
        }
        long now = System.currentTimeMillis();
        MintedToken cached = TOKEN_CACHE.get(hash);
        if (cached != null && now - cached.mintedAt < REMINT_AFTER_MS) {
            store.touch(hash, now);
            return cached.token;
        }
        try {
            String token = LoginService.getInstance().generateAndStoreToken(username, TERMINAL_OTHER,
                    LoginValidityType.REMEMBER_PASSWORD.getValidity());
            if (token == null || token.isEmpty()) {
                return null;
            }
            TOKEN_CACHE.put(hash, new MintedToken(token, now));
            store.touch(hash, now);
            return token;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 调用者用户名解析（进程内权限判定的身份输入）：
     * X-API-Key → key 属主；平台 token → 自行提取（query/Bearer/cookie）后问
     * {@link TokenProcessorManager}。
     * ⚠️ 不要用 LoginService.getUserNameFromRequest：其内部 token 提取策略忽略 query
     * 参数，op= 通道（query 带 token）会全量解析失败。解析失败返回 null。
     */
    public static String usernameFor(HttpServletRequest req) {
        String apiKey = req.getHeader("X-API-Key");
        if (apiKey != null && !apiKey.trim().isEmpty()) {
            String hash = sha256Hex(apiKey.trim());
            return hash == null ? null : McpKeyStore.getInstance().usernameOf(hash);
        }
        try {
            String token = McpRpcController.extractToken(req);
            if (token == null || token.isEmpty()) {
                return null;
            }
            return TokenProcessorManager.getCurrentProcessor().getUsername(token);
        } catch (Exception e) {
            return null;
        }
    }

    /** 256bit 随机串 → base64url 无填充明文 key，前缀 frmcp_ */
    static String generateRawKey() {
        byte[] bytes = new byte[KEY_RANDOM_BYTES];
        RANDOM.nextBytes(bytes);
        return McpKeyStore.KEY_PREFIX
                + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256Hex(String input) {
        if (input == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                String h = Integer.toHexString(0xff & b);
                if (h.length() == 1) {
                    hex.append('0');
                }
                hex.append(h);
            }
            return hex.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** 删除 key 时清缓存，属主下次调用即重铸（被删 key 即刻失效） */
    static void cancel(String hash) {
        if (StringUtils.isNotEmpty(hash)) {
            TOKEN_CACHE.remove(hash);
        }
    }
}
