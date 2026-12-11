package com.fr.plugin.frmcp;

import com.fr.stable.fun.Service;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * MCP 服务入口：POST /webroot/decision/view/report?op=frmcp_mcp。
 * 该通道不被平台登录过滤器拦截，鉴权与错误语义由本插件自控（结构化 JSON-RPC）。
 * 凭据按序解析：X-API-Key 请求头（长期密钥）→ fine_auth_token（query/Bearer/cookie）。
 */
public class McpWebService implements Service {

    public static final String ACTION_OP = "frmcp_mcp";

    @Override
    public String actionOP() {
        return ACTION_OP;
    }

    /** 本插件自身的分派入口（Service 契约是 4 参版，见底部 @Override 方法） */
    public void process(HttpServletRequest req, HttpServletResponse res, String op) throws Exception {
        if (!"POST".equalsIgnoreCase(req.getMethod())) {
            // 只允许 POST（JSON-RPC 单向请求响应）；GET/其余 405
            writeJson(res, HttpServletResponse.SC_METHOD_NOT_ALLOWED,
                    McpRpcHandler.errorResponse(null, McpRpcHandler.CODE_METHOD_NOT_FOUND,
                            "本端点仅支持 POST（无 SSE 流）"));
            return;
        }
        // X-API-Key 优先；带而无效直接回明确语义（不降级匿名透传、不误导为缺 token）
        String apiKey = req.getHeader("X-API-Key");
        String token = McpKeyAuthenticator.resolveApiKey(req);
        if (token == null) {
            if (apiKey != null && !apiKey.trim().isEmpty()) {
                writeJson(res, HttpServletResponse.SC_OK, McpRpcHandler.errorResponse(null,
                        McpRpcHandler.CODE_AUTH, "X-API-Key 无效或已被删除"));
                return;
            }
            token = McpRpcController.extractToken(req);
        }
        String username = McpKeyAuthenticator.usernameFor(req);
        String body = readBody(req);
        String response = McpRpcHandler.dispatch(body, token, username, baseUrl(req));
        if (response == null) {
            // 通知：202 无响应体
            res.setStatus(HttpServletResponse.SC_ACCEPTED);
            return;
        }
        writeJson(res, HttpServletResponse.SC_OK, response);
    }

    /** Service 接口的 11.5 双参变体（op 已由 actionOP 匹配） */
    @Override
    public void process(HttpServletRequest httpServletRequest, HttpServletResponse httpServletResponse,
                        String op, String op11) throws Exception {
        process(httpServletRequest, httpServletResponse, op);
    }

    private static void writeJson(HttpServletResponse res, int status, String body) throws Exception {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        res.setHeader("Cache-Control", "no-cache");
        byte[] bytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        res.setContentLength(bytes.length);
        res.getOutputStream().write(bytes);
        res.getOutputStream().flush();
    }

    private static String readBody(HttpServletRequest req) throws Exception {
        InputStream in = req.getInputStream();
        if (in == null) {
            return null;
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String baseUrl(HttpServletRequest req) {
        String scheme = req.getScheme();
        String host = req.getServerName();
        int port = req.getServerPort();
        boolean defaultPort = ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
        return scheme + "://" + host + (defaultPort ? "" : ":" + port) + "/webroot/decision";
    }
}
