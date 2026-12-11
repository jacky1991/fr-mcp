package com.fr.plugin.frmcp;

import com.fr.json.JSONObject;
import com.fr.third.springframework.stereotype.Controller;
import com.fr.third.springframework.web.bind.annotation.RequestBody;
import com.fr.third.springframework.web.bind.annotation.RequestMapping;
import com.fr.third.springframework.web.bind.annotation.RequestMethod;
import com.fr.third.springframework.web.bind.annotation.ResponseBody;

import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.Map;

/**
 * MCP 备用入口：POST /webroot/decision/frmcp/mcp（decision 通道）。
 * 该通道被平台全局登录过滤器罩住，无/坏 token 在过滤器层直接 302——
 * 推荐 MCP 客户端用 op= 通道（{@link McpWebService}），本通道保留作带 token 的常规调用。
 */
@Controller
@RequestMapping("/frmcp")
public class McpRpcController {

    @RequestMapping(value = "/mcp", method = RequestMethod.POST)
    @ResponseBody
    public String mcp(@RequestBody(required = false) Map<String, Object> body,
                      HttpServletRequest req, HttpServletResponse resp) throws Exception {
        JSONObject request = body == null ? null : JSONObject.mapFrom(body);
        String token = McpKeyAuthenticator.resolveApiKey(req);
        if (token == null) {
            token = extractToken(req);
        }
        String username = McpKeyAuthenticator.usernameFor(req);
        String response = McpRpcHandler.dispatch(request == null ? null : request.toString(),
                token, username, baseUrl(req));
        if (response == null) {
            // 通知：202 无响应体
            resp.setStatus(HttpServletResponse.SC_ACCEPTED);
            return "";
        }
        return response;
    }

    @RequestMapping(value = "/mcp", method = RequestMethod.GET)
    @ResponseBody
    public String mcpGet(HttpServletResponse resp) {
        // 本服务无 SSE 推送需求，GET 流不开放
        resp.setStatus(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
        return McpRpcHandler.errorResponse(null, McpRpcHandler.CODE_METHOD_NOT_FOUND,
                "本端点仅支持 POST（无 SSE 流）");
    }

    /** query fine_auth_token → Authorization: Bearer → cookie fine_auth_token */
    static String extractToken(HttpServletRequest req) {
        String t = req.getParameter("fine_auth_token");
        if (t == null || t.isEmpty()) {
            String auth = req.getHeader("Authorization");
            if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
                t = auth.substring(7).trim();
            }
        }
        if (t == null || t.isEmpty()) {
            Cookie[] cookies = req.getCookies();
            if (cookies != null) {
                for (Cookie c : cookies) {
                    if ("fine_auth_token".equals(c.getName())) {
                        t = c.getValue();
                        break;
                    }
                }
            }
        }
        return t == null || t.isEmpty() ? null : t;
    }

    /** 回环基准：同协议同 host 同端口（反向代理场景由代理保证 /webroot/decision 可达） */
    private static String baseUrl(HttpServletRequest req) {
        String scheme = req.getScheme();
        String host = req.getServerName();
        int port = req.getServerPort();
        boolean defaultPort = ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
        return scheme + "://" + host + (defaultPort ? "" : ":" + port) + "/webroot/decision";
    }
}
