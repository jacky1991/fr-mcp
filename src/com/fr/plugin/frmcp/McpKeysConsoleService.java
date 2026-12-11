package com.fr.plugin.frmcp;

import com.fr.stable.fun.Service;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * API 密钥管理页通道：GET /webroot/decision/view/report?op=frmcp_keys_console。
 * 走 op= 通道是因为浏览器普通导航（cookie）会被 /decision/** 的登录过滤器 302，
 * 本页需免登录渲染、由页内 JS 自行判断登录态。
 */
public class McpKeysConsoleService implements Service {

    public static final String ACTION_OP = "frmcp_keys_console";

    @Override
    public String actionOP() {
        return ACTION_OP;
    }

    /** 单参分派入口（Service 契约是 4 参版，见底部 @Override 方法） */
    public void process(HttpServletRequest req, HttpServletResponse res) throws Exception {
        if (!"GET".equalsIgnoreCase(req.getMethod()) && !"HEAD".equalsIgnoreCase(req.getMethod())) {
            res.setStatus(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
            return;
        }
        byte[] page;
        try (InputStream in = McpKeysConsoleService.class.getClassLoader()
                .getResourceAsStream("com/fr/plugin/frmcp/web/frmcp-keys-console.html")) {
            if (in == null) {
                res.sendError(HttpServletResponse.SC_NOT_FOUND, "console page missing");
                return;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            page = bos.toByteArray();
        }
        res.setStatus(HttpServletResponse.SC_OK);
        res.setContentType("text/html;charset=UTF-8");
        // 控制台页是兜底工具不是静态资产，禁缓存保证书签打开即最新
        res.setHeader("Cache-Control", "no-cache");
        res.setContentLength(page.length);
        if ("HEAD".equalsIgnoreCase(req.getMethod())) {
            return;
        }
        OutputStream out = res.getOutputStream();
        out.write(page);
        out.flush();
    }

    /** Service 接口的 11.5 双参变体（op 已由 actionOP 匹配） */
    @Override
    public void process(HttpServletRequest req, HttpServletResponse res, String op, String op11) throws Exception {
        process(req, res);
    }
}
