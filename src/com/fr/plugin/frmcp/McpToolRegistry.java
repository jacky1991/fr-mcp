package com.fr.plugin.frmcp;

import com.fr.json.JSONArray;
import com.fr.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

/**
 * MCP 工具注册表：6 个工具的定义（名称/描述/inputSchema）与执行。
 * 所有工具前置同一道权限门（McpAuthority.requireAccess）：能运行/查询的
 * = list_templates 列出的，与平台授权严格一致。
 */
public class McpToolRegistry {

    /** 模板/数据集执行全局并发闸（同 JVM 内所有会话共享） */
    private static final Semaphore RUN_PERMITS = new Semaphore(2);

    /** 并发闸入口（McpDatasetTools 数据集执行共用同一闸） */
    static boolean tryRunPermit() {
        return RUN_PERMITS.tryAcquire();
    }

    static void releaseRunPermit() {
        RUN_PERMITS.release();
    }

    private static final int DEFAULT_MAX_ROWS = 100;
    private static final int HARD_MAX_ROWS = 1000;
    private static final int DEFAULT_TIMEOUT_S = 60;
    private static final int HARD_MAX_TIMEOUT_S = 120;

    /** 工具定义（MCP tools/list 用） */
    public static List<JSONObject> listDefinitions() {
        List<JSONObject> tools = new ArrayList<JSONObject>();
        tools.add(def("list_templates",
                "列出当前用户有权限访问的数据模板清单（仅 .cpt/.cptx），返回 {path,name,type}；"
                        + "path 用于后续其他工具。keyword 可选，按名称过滤。",
                props()
                        .put("keyword", strProp("按名称/路径模糊过滤，可留空"))));
        tools.add(def("get_template_params",
                "查询指定模板的参数定义（名称/类型/默认值）。执行模板前必须先调用本工具了解需传哪些参数。",
                props()
                        .put("path", strProp("模板路径，来自 list_templates"))));
        tools.add(def("run_template",
                "执行指定模板并返回纯数据（忽略样式）。入参 params 为模板参数名→值的映射"
                        + "（先调 get_template_params 获取参数名）。返回行矩阵 rows 与总行数。",
                props()
                        .put("path", strProp("模板路径"))
                        .put("params", objectProp("模板参数名→字符串值；无参模板传 {}"))
                        .put("maxRows", intProp("返回的最大行数，默认 100，上限 1000"))
                        .put("timeoutSeconds", intProp("执行超时秒数，默认 60，上限 120"))));
        tools.add(def("list_template_datasets",
                "列出指定模板包含的数据集（名称/类型）。path 来自 list_templates。",
                props()
                        .put("path", strProp("模板路径，来自 list_templates"))));
        tools.add(def("get_dataset_columns",
                "查询模板内指定数据集的字段名列表。dataset 来自 list_template_datasets。",
                props()
                        .put("path", strProp("模板路径"))
                        .put("dataset", strProp("数据集名称"))));
        tools.add(def("get_dataset_data",
                "执行模板内的指定数据集，返回前几行纯数据（columns + rows）。"
                        + "params 可选：数据集参数名→值，不传则用数据集默认值。"
                        + "适合直接查数据，不必跑整个模板。",
                props()
                        .put("path", strProp("模板路径"))
                        .put("dataset", strProp("数据集名称"))
                        .put("params", objectProp("数据集参数名→字符串值，可留空"))
                        .put("maxRows", intProp("返回的最大行数，默认 10，上限 100"))));
        return tools;
    }

    /**
     * 执行工具调用。返回 text 内容（JSON 字符串，供 MCP content[0].text）。
     * username 为进程内权限判定的身份输入。
     */
    public static String call(String token, String username, String name, JSONObject args, String baseUrl) throws Exception {
        PlatformClient client = new PlatformClient(baseUrl);
        if ("list_templates".equals(name)) {
            return McpAuthority.templateListJson(client, token, username, args);
        } else if ("get_template_params".equals(name)) {
            String path = requireTemplatePath(args);
            McpAuthority.requireAccess(client, token, username, path);
            return client.templateParamsJson(token, args);
        } else if ("run_template".equals(name)) {
            return runTemplate(client, username, token, args);
        } else if ("list_template_datasets".equals(name)) {
            return McpDatasetTools.listTemplateDatasets(client, token, username, args);
        } else if ("get_dataset_columns".equals(name)) {
            return McpDatasetTools.datasetColumns(client, token, username, args);
        } else if ("get_dataset_data".equals(name)) {
            return McpDatasetTools.datasetData(client, token, username, args);
        }
        throw new NoSuchToolException(name);
    }

    /** path 提取 + 数据模板校验（仅放行 .cpt/.cptx；.frm/.fvs 无纯数据可返回） */
    static String requireTemplatePath(JSONObject args) {
        String path = args.getString("path");
        if (path == null || path.trim().isEmpty()) {
            throw new IllegalArgumentException("path 不能为空");
        }
        path = path.trim();
        if (path.toLowerCase().endsWith(".fvs")) {
            throw new IllegalArgumentException("FVS 大屏模板不支持执行或数据集读取");
        }
        if (path.toLowerCase().endsWith(".frm")) {
            throw new IllegalArgumentException("表单模板（.frm）不返回纯数据");
        }
        if (!McpAuthority.isDataTemplate(path)) {
            throw new IllegalArgumentException("仅支持数据模板（.cpt/.cptx）");
        }
        return path;
    }

    // ---------- 各工具实现 ----------

    static String runTemplate(PlatformClient client, String username, String token, JSONObject args) throws Exception {
        String path = requireTemplatePath(args);
        McpAuthority.requireAccess(client, token, username, path);
        int maxRows = clamp(args.getNumberOfInteger("maxRows", DEFAULT_MAX_ROWS), 1, HARD_MAX_ROWS);
        int timeoutS = clamp(args.getNumberOfInteger("timeoutSeconds", DEFAULT_TIMEOUT_S), 1, HARD_MAX_TIMEOUT_S);
        JSONObject paramsObj = args.getJsonObject("params");
        Map<String, String> params = new java.util.LinkedHashMap<String, String>();
        if (paramsObj != null) {
            java.util.Iterator<String> keys = paramsObj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                Object v;
                try {
                    v = paramsObj.get(k);
                } catch (com.fr.json.JSONException e) {
                    v = null;
                }
                params.put(k, v == null ? "" : String.valueOf(v));
            }
        }
        if (!RUN_PERMITS.tryAcquire()) {
            throw new IllegalStateException("已有 2 个模板/数据集执行在进行中，请稍后重试");
        }
        try {
            byte[] xlsx = client.executeTemplate(token, path.trim(), params, timeoutS * 1000);
            List<List<String>> rows = XlsxReader.read(xlsx);
            List<List<String>> slice = rows.size() > maxRows ? rows.subList(0, maxRows) : rows;
            JSONArray rowsJson = new JSONArray();
            for (List<String> row : slice) {
                JSONArray r = new JSONArray();
                for (String cell : row) {
                    r.add(cell == null ? "" : cell);
                }
                rowsJson.add(r);
            }
            JSONObject out = JSONObject.create()
                    .put("template", path.trim())
                    .put("params", params)
                    .put("totalRows", rows.size())
                    .put("returnedRows", slice.size())
                    .put("truncated", rows.size() > slice.size())
                    .put("rows", rowsJson);
            return out.toString();
        } finally {
            RUN_PERMITS.release();
        }
    }

    static int clamp(Integer v, int min, int max) {
        if (v == null) {
            return min;
        }
        return Math.max(min, Math.min(max, v));
    }

    // ---------- schema 构建助手 ----------

    private static JSONObject def(String name, String desc, JSONObject properties) {
        JSONObject o = JSONObject.create()
                .put("name", name)
                .put("description", desc);
        JSONObject schema = JSONObject.create().put("type", "object");
        if (properties != null && properties.size() > 0) {
            schema.put("properties", properties);
        }
        o.put("inputSchema", schema);
        return o;
    }

    private static JSONObject props() {
        return JSONObject.create();
    }

    private static JSONObject strProp(String desc) {
        return JSONObject.create().put("type", "string").put("description", desc);
    }

    private static JSONObject intProp(String desc) {
        return JSONObject.create().put("type", "integer").put("description", desc);
    }

    private static JSONObject objectProp(String desc) {
        return JSONObject.create().put("type", "object").put("description", desc);
    }

    public static class NoSuchToolException extends Exception {
        public NoSuchToolException(String name) {
            super("未知工具: " + name);
        }
    }
}
