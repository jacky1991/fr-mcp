package com.fr.plugin.frmcp;

import com.fr.json.JSON;
import com.fr.json.JSONArray;
import com.fr.json.JSONFactory;
import com.fr.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 平台回环客户端：以调用者 token 回环调用平台自身接口，让权限校验、参数处理
 * 走完整平台过滤器链（行为=用户本人操作）。
 * ⚠️ 查询串非 ASCII（中文参数名/值）必须双重 URL 编码：单层编码 Tomcat 直接 400。
 */
public class PlatformClient {

    /** 服务自身对外根（如 http://host:port/webroot/decision），由控制器按请求构造传入 */
    private final String baseUrl;

    public PlatformClient(String baseUrl) {
        this.baseUrl = baseUrl == null ? "" : stripTrailing(baseUrl);
    }

    /**
     * 模板树（带 privilege 标志）。返回原始 data 数组。
     */
    public JSONArray templateTree(String token) throws Exception {
        String body = httpGetJson(baseUrl + "/v10/report/templates/all/authentication"
                + "?fine_auth_token=" + enc(token));
        return dataArray(body);
    }

  /**
   * 模板参数定义。path 为模板相对路径。
   */
  public JSONArray templateParas(String token, String path) throws Exception {
        String body = httpGetJson(baseUrl + "/v10/report/template/paras"
                + "?path=" + enc(enc(path))
                + "&fine_auth_token=" + enc(token));
        return dataArray(body);
    }

    /**
   * 目录授权查询（用户侧）：GET /v10/view/entry/tree——返回调用者目录授权可见的
   * 条目树（children 嵌套），条目 path 即报表文件路径。
   * ⚠️ 必须 Bearer 头 + Referer 头双带，否则 302。
   */
  public List<Map<String, String>> visibleEntries(String token) throws Exception {
    String url = baseUrl + "/v10/view/entry/tree";
    HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
    conn.setConnectTimeout(5000);
    conn.setReadTimeout(15000);
    conn.setInstanceFollowRedirects(false);
    conn.setRequestProperty("Authorization", "Bearer " + token);
    conn.setRequestProperty("Referer", baseUrl);
    try {
      int code = conn.getResponseCode();
      if (code == 301 || code == 302 || code == 303 || code == 307) {
        throw new AuthException("平台 302 重定向（token 无效、会话过期或被同账号其他会话踢出）");
      }
      if (code >= 400) {
        throw new PlatformException(code, "");
      }
      InputStream in = conn.getInputStream();
      ByteArrayOutputStream bos = new ByteArrayOutputStream();
      try {
        byte[] buf = new byte[64 * 1024];
        int n;
        while (in != null && (n = in.read(buf)) > 0) {
          bos.write(buf, 0, n);
        }
      } finally {
        if (in != null) {
          in.close();
        }
      }
      String body = new String(bos.toByteArray(), "UTF-8");
      JSONObject obj;
      try {
        obj = JSONFactory.createJSON(JSON.OBJECT, body);
      } catch (Exception e) {
        throw new AuthException("平台返回非 JSON（token 无效或会话过期）");
      }
      List<Map<String, String>> out = new ArrayList<Map<String, String>>();
      JSONArray data = obj == null ? null : (JSONArray) obj.get("data");
      if (data != null) {
        collectEntries(data, out);
      }
      return out;
    } finally {
      conn.disconnect();
    }
  }

  /** 递归收条目树全部节点（含目录节点，path 为空由调用方过滤） */
  private static void collectEntries(JSONArray nodes, List<Map<String, String>> out) {
    if (nodes == null) {
      return;
    }
    for (int i = 0; i < nodes.size(); i++) {
      JSONObject e = nodes.getJSONObject(i);
      if (e == null) {
        continue;
      }
      Map<String, String> item = new LinkedHashMap<String, String>();
      item.put("text", e.getString("text"));
      item.put("path", e.getString("path"));
      out.add(item);
      collectEntries(e.getJsonArray("children"), out);
    }
  }

  /** 平台响应 {data:[...]} → data 数组（缺键/类型不符返回空数组） */
    @SuppressWarnings("unchecked")
    private static JSONArray dataArray(String body) throws com.fr.json.JSONException {
        JSONObject obj = JSONFactory.createJSON(JSON.OBJECT, body);
        Object data = obj == null ? null : obj.get("data");
        if (data instanceof JSONArray) {
            return (JSONArray) data;
        }
        return new JSONArray();
    }

    /**
     * 执行模板并取回 XLSX 字节（format=excel）。
     * params：参数名→值（值一律转字符串）；名称/值双重编码（见类注释）。
     */
    public byte[] executeTemplate(String token, String path, Map<String, String> params,
                                  int timeoutMs) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append(baseUrl).append("/view/report")
                .append("?viewlet=").append(enc(enc(path)))
                .append("&format=excel");
        if (params != null) {
            for (Map.Entry<String, String> e : params.entrySet()) {
                sb.append('&').append(enc(enc(e.getKey()))).append('=').append(enc(enc(e.getValue())));
            }
        }
        sb.append("&fine_auth_token=").append(enc(token));
        return httpGetBinary(sb.toString(), timeoutMs);
    }

    /**
     * 模板树 → 纯数据视图：只保留文件节点（isParent=false）且 privilege=true，
     * 按目录折叠为平铺清单 {path,name,type}。LLM 侧拿到即可执行。
     */
    public List<Map<String, Object>> accessibleTemplates(String token) throws Exception {
        JSONArray tree = templateTree(token);
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < tree.size(); i++) {
            JSONObject node = tree.getJSONObject(i);
            if (node == null || node.getObjectBoolean("isParent") == Boolean.TRUE) {
                continue;
            }
            if (!Boolean.TRUE.equals(node.getObjectBoolean("privilege"))) {
                continue;
            }
            String path = node.getString("path");
            if (path == null || path.isEmpty()) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("path", path);
            item.put("name", node.getString("text"));
            item.put("type", typeOf(path));
            out.add(item);
        }
        return out;
    }

    /**
     * list_templates：权限过滤 + 仅数据模板（.cpt/.cptx）+ keyword 过滤的平铺清单 JSON 文本。
     * .frm 导出为渲染快照（无单元格数据）、.fvs 直接回查看器页面——都不是
     * 数据消费型模板，不进清单（run_template/数据集工具另有 .fvs 明确拒执提示）。
     */
    public String templateListJson(String token, JSONObject args) throws Exception {
        String keyword = args == null ? null : args.getString("keyword");
        List<Map<String, Object>> items = accessibleTemplates(token);
        List<Object> filtered = new ArrayList<Object>();
        for (Map<String, Object> item : items) {
            String type = String.valueOf(item.get("type"));
            if (!"cpt".equals(type) && !"cptx".equals(type)) {
                continue;
            }
            if (keyword != null && !keyword.trim().isEmpty()) {
                String k = keyword.trim().toLowerCase();
                String path = String.valueOf(item.get("path")).toLowerCase();
                String name = String.valueOf(item.get("name")).toLowerCase();
                if (!path.contains(k) && !name.contains(k)) {
                    continue;
                }
            }
            filtered.add(item);
        }
        JSONArray arr = JSONFactory.createJSON(filtered);
        JSONObject out = JSONObject.create()
                .put("count", arr.size())
                .put("templates", arr);
        return out.toString();
    }

    /**
     * get_template_params：模板参数定义 JSON 文本。
     */
    public String templateParamsJson(String token, JSONObject args) throws Exception {
        String path = args == null ? null : args.getString("path");
        if (path == null || path.trim().isEmpty()) {
            throw new IllegalArgumentException("path 不能为空");
        }
        JSONArray paras = templateParas(token, path.trim());
        JSONObject out = JSONObject.create()
                .put("path", path.trim())
                .put("count", paras.size())
                .put("params", paras);
        return out.toString();
    }

    private static String typeOf(String path) {
        int dot = path.lastIndexOf('.');
        return dot >= 0 ? path.substring(dot + 1).toLowerCase() : "";
    }

    // ---------- HTTP ----------

    private String httpGetJson(String url) throws Exception {
        byte[] body = httpGet(url, 15000);
        if (looksLikeHtmlOrRedirect(body)) {
            throw new AuthException("平台返回登录跳转/HTML（token 无效或会话过期）");
        }
        return new String(body, "UTF-8");
    }

    private byte[] httpGetBinary(String url, int timeoutMs) throws Exception {
        return httpGet(url, timeoutMs);
    }

    private byte[] httpGet(String url, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(timeoutMs);
        conn.setInstanceFollowRedirects(false); // 302=鉴权跳转，自己识别
        int code = conn.getResponseCode();
        if (code == 301 || code == 302 || code == 303 || code == 307) {
            throw new AuthException("平台 302 重定向（token 无效或会话过期）");
        }
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[64 * 1024];
            int n;
            while (in != null && (n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
        } finally {
            if (in != null) {
                in.close();
            }
            conn.disconnect();
        }
        if (code >= 400) {
            throw new PlatformException(code, new String(bos.toByteArray(), "UTF-8"));
        }
        byte[] body = bos.toByteArray();
        // 执行模板场景：内容型响应直接返回（XLSX/PDF 都不是文本开头）
        if (looksLikeHtmlOrRedirect(body)) {
            throw new AuthException("平台返回 HTML 页面（token 无效、会话过期或无该模板权限）");
        }
        return body;
    }

    private static boolean looksLikeHtmlOrRedirect(byte[] body) {
        if (body == null || body.length == 0) {
            return true;
        }
        String head = new String(body, 0, Math.min(body.length, 64),
                java.nio.charset.StandardCharsets.UTF_8);
        String lower = head.toLowerCase();
        return lower.contains("<!doctype") || lower.contains("<html") || lower.contains("<?xml");
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return "";
        }
    }

    private static String stripTrailing(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    /** 鉴权失败（token 缺失/无效/过期/无权限）→ JSON-RPC -32001 */
    public static class AuthException extends Exception {
        public AuthException(String message) {
            super(message);
        }
    }

    /** 平台返回 4xx/5xx → JSON-RPC -32000（携带状态码与响应头片段） */
    public static class PlatformException extends Exception {
        private final int statusCode;

        public PlatformException(int statusCode, String bodySnippet) {
            super("平台 HTTP " + statusCode + " " + snippet(bodySnippet));
            this.statusCode = statusCode;
        }

        public int getStatusCode() {
            return statusCode;
        }

        private static String snippet(String body) {
            if (body == null) {
                return "";
            }
            String s = body.replaceAll("\\s+", " ").trim();
            return s.length() > 120 ? s.substring(0, 120) + "…" : s;
        }
    }
}
