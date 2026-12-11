package com.fr.plugin.frmcp;

import com.fr.base.TableData;
import com.fr.data.impl.NameTableData;
import com.fr.general.data.DataModel;
import com.fr.io.TemplateWorkBookIO;
import com.fr.json.JSONArray;
import com.fr.json.JSONObject;
import com.fr.main.TemplateWorkBook;
import com.fr.script.Calculator;

import java.text.SimpleDateFormat;
import java.util.Iterator;

/**
 * 数据集三工具：模板内数据集的清单、字段、前 N 行数据（全部进程内执行，无回环）。
 * 执行 = TableData.createDataModel(calculator) 全量执行 + 本地按 maxRows 切片，
 * 与设计器数据集预览同语义；参数经 calculator.set 注入，优先于数据集默认值。
 * 无执行超时（接口层无带超时的截断重载），外层靠 MCP 客户端请求超时兜底。
 */
public class McpDatasetTools {

    private static final int DATASET_DEFAULT_MAX_ROWS = 10;
    private static final int DATASET_HARD_MAX_ROWS = 100;

    private McpDatasetTools() {
    }

    // ---------- 工具实现（McpToolRegistry 分发进来） ----------

    /**
     * list_template_datasets：模板内数据集清单 {name,type}。
     */
    static String listTemplateDatasets(PlatformClient client, String token, String username, JSONObject args) throws Exception {
        String path = McpToolRegistry.requireTemplatePath(args);
        McpAuthority.requireAccess(client, token, username, path);
        TemplateWorkBook wb = TemplateWorkBookIO.readTemplateWorkBook(path);
        try {
            JSONArray arr = new JSONArray();
            Iterator<String> it = wb.getTableDataNameIterator();
            while (it != null && it.hasNext()) {
                String name = it.next();
                JSONObject o = JSONObject.create().put("name", name);
                o.put("type", typeOf(wb.getTableData(name)));
                arr.add(o);
            }
            return JSONObject.create()
                    .put("path", path)
                    .put("count", arr.size())
                    .put("datasets", arr)
                    .toString();
        } finally {
            releaseBook(wb);
        }
    }

    /**
     * get_dataset_columns：数据集字段名（执行后读 DataModel 元数据）。
     */
    static String datasetColumns(PlatformClient client, String token, String username, JSONObject args) throws Exception {
        String path = McpToolRegistry.requireTemplatePath(args);
        String dataset = requireDataset(args);
        McpAuthority.requireAccess(client, token, username, path);
        TemplateWorkBook wb = TemplateWorkBookIO.readTemplateWorkBook(path);
        try {
            TableData td = findDataset(wb, dataset);
            Calculator c = buildCalculator(args);
            DataModel dm = td.createDataModel(c);
            try {
                JSONArray columns = new JSONArray();
                for (int i = 0; i < dm.getColumnCount(); i++) {
                    columns.add(dm.getColumnName(i));
                }
                return JSONObject.create()
                        .put("path", path)
                        .put("dataset", dataset)
                        .put("count", columns.size())
                        .put("columns", columns)
                        .toString();
            } finally {
                dm.release();
            }
        } finally {
            releaseBook(wb);
        }
    }

    /**
     * get_dataset_data：执行数据集返回前 N 行纯数据（columns + rows）。
     */
    static String datasetData(PlatformClient client, String token, String username, JSONObject args) throws Exception {
        String path = McpToolRegistry.requireTemplatePath(args);
        String dataset = requireDataset(args);
        int maxRows = McpToolRegistry.clamp(args.getNumberOfInteger("maxRows", DATASET_DEFAULT_MAX_ROWS),
                1, DATASET_HARD_MAX_ROWS);
        McpAuthority.requireAccess(client, token, username, path);
        TemplateWorkBook wb = TemplateWorkBookIO.readTemplateWorkBook(path);
        try {
            TableData td = findDataset(wb, dataset);
            Calculator c = buildCalculator(args);
            if (!McpToolRegistry.tryRunPermit()) {
                throw new IllegalStateException("已有 2 个模板/数据集执行在进行中，请稍后重试");
            }
            try {
                DataModel dm = td.createDataModel(c);
                try {
                    int total = dm.getRowCount();
                    int returned = Math.min(total, maxRows);
                    JSONArray columns = new JSONArray();
                    for (int i = 0; i < dm.getColumnCount(); i++) {
                        columns.add(dm.getColumnName(i));
                    }
                    JSONArray rows = new JSONArray();
                    for (int r = 0; r < returned; r++) {
                        JSONArray row = new JSONArray();
                        for (int col = 0; col < dm.getColumnCount(); col++) {
                            row.add(stringify(dm.getValueAt(r, col)));
                        }
                        rows.add(row);
                    }
                    JSONObject out = JSONObject.create()
                            .put("path", path)
                            .put("dataset", dataset)
                            .put("columns", columns)
                            .put("totalRows", total)
                            .put("returnedRows", returned)
                            .put("truncated", total > returned)
                            .put("rows", rows);
                    return out.toString();
                } finally {
                    dm.release();
                }
            } finally {
                McpToolRegistry.releaseRunPermit();
            }
        } finally {
            releaseBook(wb);
        }
    }

    // ---------- 链路助手 ----------

    private static TableData findDataset(TemplateWorkBook wb, String dataset) {
        TableData td = wb.getTableData(dataset);
        if (td == null) {
            throw new IllegalArgumentException("模板不含数据集: " + dataset
                    + "，可先调 list_template_datasets 查看清单");
        }
        if (td instanceof NameTableData) {
            // NameTableData 是按名引用的包装层，解包取真实数据集
            TableData inner = ((NameTableData) td).getTableData();
            if (inner != null) {
                td = inner;
            }
        }
        return td;
    }

    /**
     * 参数注入：params 键值全部 calculator.set（用户值优先于数据集定义默认值）。
     */
    private static Calculator buildCalculator(JSONObject args) {
        Calculator c = Calculator.createCalculator();
        JSONObject paramsObj = null;
        try {
            paramsObj = args.getJsonObject("params");
        } catch (com.fr.json.JSONException e) {
            paramsObj = null;
        }
        if (paramsObj != null) {
            Iterator<String> keys = paramsObj.keys();
            while (keys != null && keys.hasNext()) {
                String k = keys.next();
                Object v;
                try {
                    v = paramsObj.get(k);
                } catch (com.fr.json.JSONException e) {
                    v = null;
                }
                c.set(k, v == null ? "" : String.valueOf(v));
            }
        }
        return c;
    }

    private static String requireDataset(JSONObject args) {
        String dataset = args.getString("dataset");
        if (dataset == null || dataset.trim().isEmpty()) {
            throw new IllegalArgumentException("dataset 不能为空");
        }
        return dataset.trim();
    }

    /**
     * 数据集类型友好名；未收录类型回落类简单名。
     */
    private static String typeOf(TableData td) {
        if (td == null) {
            return "未知";
        }
        String simple = td.getClass().getSimpleName();
        if ("DBTableData".equals(simple)) {
            return "SQL";
        }
        if ("EmbeddedTableData".equals(simple)) {
            return "内置数据";
        }
        if ("ClassTableData".equals(simple) || "CustomTableData".equals(simple)) {
            return "程序";
        }
        if ("ExcelTableData".equals(simple) || "FileTableData".equals(simple)) {
            return "文件";
        }
        if ("TextTableData".equals(simple)) {
            return "文本";
        }
        if ("XMLTableData".equals(simple)) {
            return "XML";
        }
        if ("ConditionTableData".equals(simple)) {
            return "条件";
        }
        if ("UnionTableData".equals(simple)) {
            return "联合";
        }
        if ("RecursionTableData".equals(simple)) {
            return "递归SQL";
        }
        return simple;
    }

    /**
     * 值→文本（对齐 run_template 纯文本矩阵语义）：null 空串、日期格式化、二进制占位。
     */
    private static String stringify(Object v) {
        if (v == null || v instanceof com.fr.stable.Primitive) {
            return "";
        }
        if (v instanceof java.util.Date) {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format((java.util.Date) v);
        }
        if (v instanceof java.util.Calendar) {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(((java.util.Calendar) v).getTime());
        }
        if (v instanceof byte[]) {
            return "(binary " + ((byte[]) v).length + "B)";
        }
        return String.valueOf(v);
    }

    /** 数据集执行资源已在 DataModel.release() 释放，模板对象交给 GC */
    private static void releaseBook(TemplateWorkBook wb) {
    }
}
