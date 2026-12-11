package com.fr.plugin.frmcp;

import com.fr.json.JSON;
import com.fr.json.JSONArray;
import com.fr.json.JSONException;
import com.fr.json.JSONFactory;
import com.fr.json.JSONObject;

/**
 * MCP JSON-RPC 分发核心（通道无关）：decision 控制器与 op= WebService 两个入口都委托到这里。
 *
 * 入参：rawBody=请求体 JSON 文本（null/非法 → -32602），token=调用方凭据，
 * username=调用者用户名（进程内权限判定的身份输入），baseUrl=回环基准。
 * 返回响应体文本；通知返回 null（调用方写 202/空体）。
 */
public class McpRpcHandler {

    static final String DEFAULT_PROTOCOL_VERSION = "2025-06-18";
    static final int CODE_AUTH = -32001;        // token 缺失/无效/过期/无权限
    static final int CODE_PLATFORM = -32000;    // 平台侧错误（HTTP 4xx/5xx、引擎失败）
    static final int CODE_METHOD_NOT_FOUND = -32601;
    static final int CODE_INVALID_PARAMS = -32602;

    /**
     * @return 响应体 JSON 文本；通知返回 null（调用方自行写 202 无响应体）
     */
    public static String dispatch(String rawBody, String token, String username, String baseUrl) {
        JSONObject request = parse(rawBody);
        if (request == null || request.size() == 0) {
            return errorResponse(null, CODE_INVALID_PARAMS, "请求体不是合法 JSON 对象");
        }
        Object id = opt(request, "id");
        // 通知（无 id）：按 Streamable HTTP 规范 202 无响应体
        if (id == null) {
            return null;
        }
        String method = request.getString("method");

        if ("initialize".equals(method)) {
            return initialize(id, token, username, optJsonObject(request, "params"));
        }
        if ("tools/list".equals(method)) {
            if (token == null) {
                return errorResponse(id, CODE_AUTH,
                        "缺少凭据（X-API-Key 请求头，或 fine_auth_token query/Bearer/cookie 任一携带）");
            }
            JSONArray tools = new JSONArray();
            for (JSONObject def : McpToolRegistry.listDefinitions()) {
                tools.add(def);
            }
            return okResponse(id, JSONObject.create().put("tools", tools));
        }
        if ("tools/call".equals(method)) {
            return toolsCall(id, token, username, optJsonObject(request, "params"), baseUrl);
        }
        if ("ping".equals(method)) {
            return okResponse(id, JSONObject.create());
        }
        return errorResponse(id, CODE_METHOD_NOT_FOUND, "不支持的方法: " + method);
    }

    private static String initialize(Object id, String token, String username, JSONObject params) {
        if (token == null) {
            return errorResponse(id, CODE_AUTH,
                    "缺少凭据（X-API-Key 请求头，或 fine_auth_token query/Bearer/cookie 任一携带）");
        }
        if (username == null || McpAuthority.userIdOf(username) == null) {
            return errorResponse(id, CODE_AUTH, "token 校验失败（无效、过期或用户不存在）");
        }
        String requested = params == null ? null : params.getString("protocolVersion");
        JSONObject result = JSONObject.create()
                .put("protocolVersion", requested == null || requested.isEmpty()
                        ? DEFAULT_PROTOCOL_VERSION : requested)
                .put("capabilities", JSONObject.create().put("tools", JSONObject.create()
                        .put("listChanged", false)))
                .put("serverInfo", JSONObject.create()
                        .put("name", "fr-mcp")
                        .put("version", "1.2.0"));
        return okResponse(id, result);
    }

    private static String toolsCall(Object id, String token, String username, JSONObject params, String baseUrl) {
        if (token == null) {
            return errorResponse(id, CODE_AUTH, "缺少凭据");
        }
        String name = params == null ? null : params.getString("name");
        if (name == null || name.isEmpty()) {
            return errorResponse(id, CODE_INVALID_PARAMS, "缺少工具名 name");
        }
        JSONObject args = optJsonObject(params, "arguments");
        if (args == null) {
            args = JSONObject.create();
        }
        try {
            String text = McpToolRegistry.call(token, username, name, args, baseUrl);
            return okResponse(id, JSONObject.create()
                    .put("content", new JSONArray().add(JSONObject.create()
                            .put("type", "text").put("text", text)))
                    .put("isError", false));
        } catch (PlatformClient.AuthException e) {
            return errorResponse(id, CODE_AUTH, e.getMessage());
        } catch (PlatformClient.PlatformException e) {
            return toolError(id, "平台错误：" + e.getMessage());
        } catch (IllegalArgumentException e) {
            return errorResponse(id, CODE_INVALID_PARAMS, e.getMessage());
        } catch (McpToolRegistry.NoSuchToolException e) {
            return errorResponse(id, CODE_METHOD_NOT_FOUND, e.getMessage());
        } catch (IllegalStateException e) {
            return toolError(id, e.getMessage());
        } catch (Exception e) {
            return toolError(id, "执行失败：" + e.getMessage());
        }
    }

    /**
     * 工具级业务失败：按 MCP 规范走 result.isError=true（区别于协议级 JSON-RPC error），
     * LLM 可读到失败原因并自行调整。
     */
    private static String toolError(Object id, String message) {
        JSONObject result = JSONObject.create()
                .put("content", new JSONArray().add(JSONObject.create()
                        .put("type", "text").put("text", message)))
                .put("isError", true);
        return okResponse(id, result);
    }

    // ---------- 解析与响应 ----------

    private static JSONObject parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            JSONObject obj = JSONFactory.createJSON(JSON.OBJECT, raw);
            return obj;
        } catch (Exception e) {
            return null;
        }
    }

    private static String okResponse(Object id, JSONObject result) {
        return JSONObject.create()
                .put("jsonrpc", "2.0")
                .put("id", id)
                .put("result", result)
                .toString();
    }

    static String errorResponse(Object id, int code, String message) {
        return JSONObject.create()
                .put("jsonrpc", "2.0")
                .put("id", id)
                .put("error", JSONObject.create().put("code", code).put("message", message))
                .toString();
    }

    // ---------- com.fr.json 容错取值（缺键不抛） ----------

    private static Object opt(JSONObject o, String key) {
        if (o == null) {
            return null;
        }
        try {
            Object v = o.get(key);
            if (v == null || JSONObject.NULL.equals(v)) {
                return null;
            }
            return v;
        } catch (JSONException e) {
            return null;
        }
    }

    private static JSONObject optJsonObject(JSONObject o, String key) {
        try {
            return o == null ? null : o.getJsonObject(key);
        } catch (JSONException e) {
            return null;
        }
    }
}
