package com.fr.plugin.frmcp;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 极简 XLSX 读取器：FR 预览链路 format=excel 导出的是 XLSX（zip+XML），
 * 平台自带的 POI 只有 HSSF（无 XSSF），故自行解析。
 * 只关心数据：sharedStrings + 单元格值（共享串/内联串/数字原样文本），样式全部忽略。
 * 取第一个 worksheet（FR 导出单 sheet），列位置按 r 属性（A1 记法）归位，空单元格补空串。
 */
public class XlsxReader {

    /** 行×列字符串矩阵 */
    public static List<List<String>> read(byte[] xlsx) throws Exception {
        Map<String, byte[]> entries = readEntries(xlsx);
        List<String> shared = parseSharedStrings(entries.get("xl/sharedStrings.xml"));
        byte[] sheet = entries.get("xl/worksheets/sheet1.xml");
        if (sheet == null) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                if (e.getKey().startsWith("xl/worksheets/") && e.getKey().endsWith(".xml")) {
                    sheet = e.getValue();
                    break;
                }
            }
        }
        List<List<String>> rows = new ArrayList<List<String>>();
        if (sheet != null) {
            parseSheet(sheet, shared, rows);
        }
        return rows;
    }

    private static Map<String, byte[]> readEntries(byte[] xlsx) throws Exception {
        Map<String, byte[]> out = new LinkedHashMap<String, byte[]>();
        ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(xlsx));
        try {
            ZipEntry e;
            byte[] buf = new byte[64 * 1024];
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) {
                    continue;
                }
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                int n;
                while ((n = zin.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                out.put(e.getName(), bos.toByteArray());
            }
        } finally {
            zin.close();
        }
        return out;
    }

    private static List<String> parseSharedStrings(byte[] xml) throws Exception {
        List<String> out = new ArrayList<String>();
        if (xml == null) {
            return out;
        }
        XMLStreamReader r = factory().createXMLStreamReader(new ByteArrayInputStream(xml));
        try {
            StringBuilder cur = null;
            boolean inSi = false;
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT && "si".equals(r.getLocalName())) {
                    inSi = true;
                    cur = new StringBuilder();
                } else if (ev == XMLStreamConstants.END_ELEMENT && "si".equals(r.getLocalName())) {
                    out.add(cur == null ? "" : cur.toString());
                    inSi = false;
                    cur = null;
                } else if (inSi && ev == XMLStreamConstants.CHARACTERS) {
                    if (cur != null) {
                        cur.append(r.getText());
                    }
                }
            }
        } finally {
            r.close();
        }
        return out;
    }

    private static void parseSheet(byte[] xml, List<String> shared, List<List<String>> rows) throws Exception {
        XMLStreamReader r = factory().createXMLStreamReader(new ByteArrayInputStream(xml));
        try {
            Map<Integer, String> curCells = null;
            int col = 0;
            String cellType = null;
            String vBuf = null;      // <v> 文本
            boolean inV = false;
            String inlineBuf = null; // <is> 内联串文本
            boolean inInline = false;
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    String name = r.getLocalName();
                    if ("row".equals(name)) {
                        curCells = new LinkedHashMap<Integer, String>();
                    } else if ("c".equals(name)) {
                        cellType = attr(r, "t");
                        col = colIndex(attr(r, "r"));
                        vBuf = null;
                        inlineBuf = null;
                    } else if ("v".equals(name)) {
                        inV = true;
                        vBuf = new String();
                    } else if ("is".equals(name)) {
                        inInline = true;
                        inlineBuf = new String();
                    }
                } else if (ev == XMLStreamConstants.CHARACTERS) {
                    if (inV && vBuf != null) {
                        vBuf = vBuf + r.getText();
                    } else if (inInline && inlineBuf != null) {
                        inlineBuf = inlineBuf + r.getText();
                    }
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    String name = r.getLocalName();
                    if ("v".equals(name)) {
                        inV = false;
                    } else if ("is".equals(name)) {
                        inInline = false;
                    } else if ("c".equals(name)) {
                        curCells.put(col, cellValue(cellType, vBuf, inlineBuf, shared));
                        cellType = null;
                        vBuf = null;
                        inlineBuf = null;
                    } else if ("row".equals(name)) {
                        if (curCells != null) {
                            List<String> row = new ArrayList<String>();
                            int width = 0;
                            for (Integer k : curCells.keySet()) {
                                if (k + 1 > width) {
                                    width = k + 1;
                                }
                            }
                            for (int i = 0; i < width; i++) {
                                String v = curCells.get(i);
                                row.add(v == null ? "" : v);
                            }
                            rows.add(row);
                        }
                        curCells = null;
                    }
                }
            }
        } finally {
            r.close();
        }
    }

    private static String cellValue(String cellType, String vBuf, String inlineBuf, List<String> shared) {
        if ("inlineStr".equals(cellType)) {
            return inlineBuf == null ? "" : inlineBuf;
        }
        if (vBuf == null || vBuf.isEmpty()) {
            return "";
        }
        if ("s".equals(cellType)) {
            try {
                int idx = Integer.parseInt(vBuf.trim());
                return idx >= 0 && idx < shared.size() ? shared.get(idx) : "";
            } catch (NumberFormatException ignore) {
                return "";
            }
        }
        // 数字/布尔等：骨架原样返回文本（日期序列号不换算，TODO 按需加 1900 日期换算）
        return vBuf;
    }

    /** A1 → 0 基列号 */
    private static int colIndex(String ref) {
        if (ref == null || ref.isEmpty()) {
            return 0;
        }
        int col = 0;
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                col = col * 26 + (c - 'A' + 1) - 1;
            } else if (c >= 'a' && c <= 'z') {
                col = col * 26 + (c - 'a' + 1) - 1;
            } else {
                break;
            }
        }
        return col;
    }

    private static String attr(XMLStreamReader r, String name) {
        for (int i = 0; i < r.getAttributeCount(); i++) {
            if (name.equals(r.getAttributeLocalName(i))) {
                return r.getAttributeValue(i);
            }
        }
        return null;
    }

    private static XMLInputFactory factory() {
        XMLInputFactory f = XMLInputFactory.newInstance();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, Boolean.FALSE);
        return f;
    }
}
