package com.fr.plugin.frmcp;

import com.fr.decision.webservice.bean.entry.FileNodeBean;
import com.fr.decision.webservice.v10.entry.ReportEntryService;
import com.fr.decision.webservice.v10.user.UserService;
import com.fr.json.JSONArray;
import com.fr.json.JSONFactory;
import com.fr.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 进程内权限判定（闭合工具面的核心）：调用者可访问的模板集合来自两个授权来源——
 * 目录授权（/v10/view/entry/tree，管理系统→目录→授权分配的报表）与
 * 报表文件权限（ReportEntryService.getReportTemplateAuthTree）。
 * list_templates 与各工具的权限门使用同一份数据，保证「能运行的 = 列出的」。
 */
public class McpAuthority {

    /** 数据模板扩展名（清单只收、执行只放行这两个） */
    static final String[] DATA_EXTENSIONS = {"cpt", "cptx"};

    private McpAuthority() {
    }

    /**
     * username → userId。
     * ⚠️ 必须走 UserService.getCurrentUserId(String)，不要用 UserService.getUser(String)——
     * 后者按 userId 查询，传 username 恒查无此人。查无此人/异常返回 null。
     */
    static String userIdOf(String username) {
        if (username == null || username.trim().isEmpty()) {
            return null;
        }
        try {
            return UserService.getInstance().getCurrentUserId(username.trim());
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 闭合门：path 必须出现在调用者的可访问集合里（清单成员判定，与 list_templates 同数据）。
     * 身份解析失败/引擎异常一律 false（fail-closed）。
     */
    static boolean canAccess(PlatformClient client, String token, String username, String path) {
        if (path == null || path.trim().isEmpty() || !isDataTemplate(path.trim())) {
            return false;
        }
        Set<String> accessible = accessiblePaths(client, token, username);
        return accessible.contains(path.trim());
    }

    /**
     * 权限门：不通过抛 AuthException（JSON-RPC -32001）。
     */
    static void requireAccess(PlatformClient client, String token, String username, String path)
            throws PlatformClient.AuthException {
        if (!canAccess(client, token, username, path)) {
            throw new PlatformClient.AuthException("无该模板权限或路径不存在: " + path);
        }
    }

    /**
     * list_templates：调用者的 cpt/cptx 可访问平铺清单，keyword 过滤。
     * 数据源 = 目录授权条目 ∪ 报表权限树（与门完全同数据）。
     */
    public static String templateListJson(PlatformClient client, String token, String username,
                                          JSONObject args) throws Exception {
        String userId = userIdOf(username);
        if (userId == null) {
            throw new PlatformClient.AuthException("调用者身份无法解析（token 无效或用户不存在）");
        }
        String keyword = args == null ? null : args.getString("keyword");
        // path → 条目（目录条目优先取名=用户看到的目录名，报表权限树节点兜底）
        Map<String, JSONObject> merged = new LinkedHashMap<String, JSONObject>();
        try {
            for (Map<String, String> e : client.visibleEntries(token)) {
                String p = e.get("path");
                if (p == null || !isDataTemplate(p)) {
                    continue;
                }
                String type = typeOf(p);
                if (!"cpt".equals(type) && !"cptx".equals(type)) {
                    continue;
                }
                merged.put(p.trim(), JSONObject.create()
                        .put("path", p.trim())
                        .put("name", e.get("text"))
                        .put("type", type));
            }
        } catch (Exception ignore) {
            // 目录体系异常不阻断——还有报表权限树来源
        }
        try {
            List<FileNodeBean> tree = ReportEntryService.getInstance().getReportTemplateAuthTree(userId, "");
            if (tree != null) {
                for (FileNodeBean node : tree) {
                    if (node.getIsParent() || !node.isPrivilege()) {
                        continue;
                    }
                    String path = node.getPath();
                    if (path == null || path.isEmpty() || !isDataTemplate(path)) {
                        continue;
                    }
                    String key = path.trim();
                    if (!merged.containsKey(key)) {
                        merged.put(key, JSONObject.create()
                                .put("path", key)
                                .put("name", node.getText())
                                .put("type", typeOf(key)));
                    }
                }
            }
        } catch (Exception ignore) {
            // 权限树异常不阻断
        }
        List<Object> items = new ArrayList<Object>();
        for (JSONObject item : merged.values()) {
            if (keyword != null && !keyword.trim().isEmpty()) {
                String k = keyword.trim().toLowerCase();
                String path = String.valueOf(item.get("path")).toLowerCase();
                String name = String.valueOf(item.get("name")).toLowerCase();
                if (!path.contains(k) && !name.contains(k)) {
                    continue;
                }
            }
            items.add(item);
        }
        JSONArray arr = JSONFactory.createJSON(items);
        return JSONObject.create()
                .put("count", arr.size())
                .put("templates", arr)
                .toString();
    }

    /** 调用者的可访问数据模板路径全集（两个授权来源取并集） */
    private static Set<String> accessiblePaths(PlatformClient client, String token, String username) {
        Set<String> out = new HashSet<String>();
        String userId = userIdOf(username);
        if (userId == null) {
            return out;
        }
        // ①目录授权体系：管理系统→目录→授权 分配的报表条目（回环用户侧树接口）
        try {
            for (Map<String, String> e : client.visibleEntries(token)) {
                String p = e.get("path");
                if (p != null && isDataTemplate(p)) {
                    out.add(p.trim());
                }
            }
        } catch (Exception ignore) {
            // 目录体系异常不阻断——还有报表权限树来源
        }
        // ②报表权限树（设计器侧报表文件授权）
        try {
            List<FileNodeBean> tree = ReportEntryService.getInstance().getReportTemplateAuthTree(userId, "");
            if (tree != null) {
                for (FileNodeBean node : tree) {
                    if (!node.getIsParent() && node.isPrivilege() && node.getPath() != null) {
                        out.add(node.getPath().trim());
                    }
                }
            }
        } catch (Exception ignore) {
            // 权限树异常不阻断
        }
        return out;
    }

    /** path 是否数据模板（cpt/cptx） */
    static boolean isDataTemplate(String path) {
        String type = typeOf(path);
        return "cpt".equals(type) || "cptx".equals(type);
    }

    private static String typeOf(String path) {
        int dot = path.lastIndexOf('.');
        return dot >= 0 ? path.substring(dot + 1).toLowerCase() : "";
    }
}
