package com.fr.plugin.frmcp;

import com.fr.decision.webservice.Response;
import com.fr.decision.webservice.annotation.LoginStatusChecker;
import com.fr.decision.webservice.v10.login.LoginService;
import com.fr.json.JSONObject;
import com.fr.third.springframework.stereotype.Controller;
import com.fr.third.springframework.web.bind.annotation.RequestBody;
import com.fr.third.springframework.web.bind.annotation.RequestMapping;
import com.fr.third.springframework.web.bind.annotation.RequestMethod;
import com.fr.third.springframework.web.bind.annotation.ResponseBody;

import javax.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP API key 自助管理端点（decision 通道，平台登录过滤器 + @LoginStatusChecker 双保险）：
 * 身份一律取当前请求 token 用户（LoginService.getUserNameFromRequest），只能看/删自己的 key。
 *
 * GET  /webroot/decision/frmcp/keys          → 列当前用户 key（hash/name/created/lastUsed）
 * POST /webroot/decision/frmcp/keys {name}   → 生成新 key；明文仅本次响应返回一次，落库只存 SHA-256
 * POST /webroot/decision/frmcp/keys/delete {hash} → 删自己的 key（顺手清 token 缓存）
 * 兜底控制台页在 op= 通道（McpKeysConsoleService，op=frmcp_keys_console），不在本控制器
 *
 * 响应恒 Response.ok + {ok, message?, keys?/key?...} 载荷。
 *
 * 明文 key 形态 frmcp_<43字符 base64url>（256 bit 熵）；客户端携带方式：MCP 请求头
 * X-API-Key: <明文>。限每用户 10 把；名称限 50 字符。
 */
@Controller
@RequestMapping("/frmcp/keys")
public class McpKeyController {

    private static final int MAX_NAME_LEN = 50;

    @RequestMapping(method = RequestMethod.GET)
    @ResponseBody
    @LoginStatusChecker
    public Response list(HttpServletRequest req) {
        String username = currentUserName(req);
        if (username == null) {
            return fail("无法识别当前用户，请重新登录");
        }
        List<Map<String, Object>> keys = new ArrayList<>();
        for (JSONObject item : McpKeyStore.getInstance().listByUser(username)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("hash", item.getString("hash"));
            row.put("name", item.getString("name"));
            row.put("created", item.optLong("created"));
            row.put("lastUsed", item.optLong("lastUsed"));
            keys.add(row);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("ok", true);
        data.put("keys", keys);
        data.put("limit", McpKeyStore.MAX_KEYS_PER_USER);
        return Response.ok(data);
    }

    @RequestMapping(method = RequestMethod.POST)
    @ResponseBody
    @LoginStatusChecker
    public Response create(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        String username = currentUserName(req);
        if (username == null) {
            return fail("无法识别当前用户，请重新登录");
        }
        McpKeyStore store = McpKeyStore.getInstance();
        if (store.countByUser(username) >= McpKeyStore.MAX_KEYS_PER_USER) {
            return fail("每个用户最多 " + McpKeyStore.MAX_KEYS_PER_USER + " 把密钥，请先删除不用的");
        }
        Object nameObj = body == null ? null : body.get("name");
        String name = nameObj == null ? "" : String.valueOf(nameObj).trim();
        if (name.length() > MAX_NAME_LEN) {
            name = name.substring(0, MAX_NAME_LEN);
        }
        String rawKey = McpKeyAuthenticator.generateRawKey();
        String hash = McpKeyAuthenticator.sha256Hex(rawKey);
        if (hash == null) {
            return fail("密钥生成失败，请重试");
        }
        long now = System.currentTimeMillis();
        if (!store.add(hash, username, name, now)) {
            return fail("密钥生成冲突，请重试");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("ok", true);
        data.put("hash", hash);
        data.put("name", name.isEmpty() ? "API Key" : name);
        data.put("created", now);
        data.put("key", rawKey); // 明文仅此一次
        return Response.ok(data);
    }

    /** 删除（POST 而非 REST DELETE：FR 控制器 shim 对带 body 的 DELETE 兼容性未验证，走 POST 稳妥） */
    @RequestMapping(value = "/delete", method = RequestMethod.POST)
    @ResponseBody
    @LoginStatusChecker
    public Response delete(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        String username = currentUserName(req);
        if (username == null) {
            return fail("无法识别当前用户，请重新登录");
        }
        Object hashObj = body == null ? null : body.get("hash");
        String hash = hashObj == null ? "" : String.valueOf(hashObj).trim();
        if (hash.isEmpty()) {
            return fail("缺少 hash");
        }
        if (!McpKeyStore.getInstance().remove(username, hash)) {
            return fail("密钥不存在或不属于当前用户");
        }
        McpKeyAuthenticator.cancel(hash);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("ok", true);
        return Response.ok(data);
    }

    private static Response fail(String message) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("ok", false);
        data.put("message", message);
        return Response.ok(data);
    }

    private static String currentUserName(HttpServletRequest req) {
        try {
            return LoginService.getInstance().getUserNameFromRequest(req);
        } catch (Exception e) {
            return null;
        }
    }
}
