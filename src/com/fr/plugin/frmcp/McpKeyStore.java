package com.fr.plugin.frmcp;

import com.fr.config.ConfigContext;
import com.fr.config.DefaultConfiguration;
import com.fr.config.holder.Conf;
import com.fr.config.holder.factory.Holders;
import com.fr.json.JSON;
import com.fr.json.JSONFactory;
import com.fr.json.JSONObject;
import com.fr.stable.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * API key 存储（平台配置持久化）：单 Conf 持 JSON，键=SHA-256 hex（不存明文，明文仅创建
 * 响应返回一次），值={user,name,created,lastUsed}。每用户上限 10 把。
 */
public class McpKeyStore extends DefaultConfiguration {

    /** 每用户 key 数量上限 */
    static final int MAX_KEYS_PER_USER = 10;
    /** 明文 key 前缀（便于客户端/MCP 配置里肉眼识别凭据类型） */
    static final String KEY_PREFIX = "frmcp_";

    private static volatile McpKeyStore config = null;

    public static McpKeyStore getInstance() {
        if (config == null) {
            config = ConfigContext.getConfigInstance(McpKeyStore.class);
        }
        return config;
    }

    // keysJson：{ "<sha256hex>": {"user":"用户名","name":"密钥名称","created":1736000000000,"lastUsed":0} }
    private Conf<String> keysJson = Holders.simple(StringUtils.EMPTY);

    @Override
    public Object clone() throws CloneNotSupportedException {
        McpKeyStore cloned = (McpKeyStore) super.clone();
        cloned.keysJson = (Conf<String>) keysJson.clone();
        return cloned;
    }

    // ---------- 读取 ----------

    private JSONObject readAll() {
        String raw = keysJson.get();
        if (raw == null || raw.trim().isEmpty()) {
            return JSONObject.create();
        }
        try {
            Object parsed = JSONFactory.createJSON(JSON.OBJECT, raw);
            return parsed instanceof JSONObject ? (JSONObject) parsed : JSONObject.create();
        } catch (Exception e) {
            // 存储损坏不抛异常炸请求：按空表处理（finedb 侧异常进日志由调用方感知）
            return JSONObject.create();
        }
    }

    private void writeAll(JSONObject all) {
        keysJson.set(all.toString());
    }

    /** 某用户的全部 key 条目（含 hash），created 降序 */
    public List<JSONObject> listByUser(String username) {
        JSONObject all = readAll();
        List<JSONObject> out = new ArrayList<>();
        // com.fr.json 无 keySet()，键集走 toMap()
        for (Map.Entry<String, Object> entry : all.toMap().entrySet()) {
            String hash = entry.getKey();
            JSONObject item = optObj(all, hash);
            if (item != null && username != null && username.equals(item.getString("user"))) {
                JSONObject view = JSONObject.create()
                        .put("hash", hash)
                        .put("name", StringUtils.EMPTY.equals(nvl(item.getString("name")))
                                ? "API Key" : item.getString("name"))
                        .put("created", optLong(item, "created"))
                        .put("lastUsed", optLong(item, "lastUsed"));
                out.add(view);
            }
        }
        out.sort((a, b) -> Long.compare(b.optLong("created"), a.optLong("created")));
        return out;
    }

    /** hash → 属主用户名；未命中返回 null */
    public String usernameOf(String hash) {
        if (hash == null || hash.isEmpty()) {
            return null;
        }
        JSONObject item = optObj(readAll(), hash);
        return item == null ? null : item.getString("user");
    }

    /** 落库新 key。hash 重复（理论不可能）返回 false */
    public synchronized boolean add(String hash, String username, String name, long created) {
        JSONObject all = readAll();
        if (all.containsKey(hash)) {
            return false;
        }
        writeAll(all.put(hash, JSONObject.create()
                .put("user", username)
                .put("name", name == null || name.isEmpty() ? "API Key" : name)
                .put("created", created)
                .put("lastUsed", 0L)));
        return true;
    }

    /** 删除（仅属主可删），删了返回 true */
    public synchronized boolean remove(String username, String hash) {
        JSONObject all = readAll();
        JSONObject item = optObj(all, hash);
        if (item == null || username == null || !username.equals(item.getString("user"))) {
            return false;
        }
        all.remove(hash);
        writeAll(all);
        return true;
    }

    /** 刷新 lastUsed。节流：距存量值不足 60s 不写（MCP 调用高频，防配置写风暴） */
    public void touch(String hash, long now) {
        try {
            JSONObject all = readAll();
            JSONObject item = optObj(all, hash);
            if (item == null) {
                return;
            }
            long last = optLong(item, "lastUsed");
            if (now - last < 60_000L) {
                return;
            }
            writeAll(all.put(hash, item.put("lastUsed", now)));
        } catch (Exception ignore) {
            // lastUsed 是纯统计字段，写失败不干扰调用
        }
    }

    /** 统计：某用户 key 数量（上限校验用） */
    public int countByUser(String username) {
        return listByUser(username).size();
    }

    // ---------- 小工具 ----------

    private static JSONObject optObj(JSONObject all, String key) {
        try {
            Object v = all.get(key);
            return v instanceof JSONObject ? (JSONObject) v : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static long optLong(JSONObject o, String key) {
        try {
            return o.optLong(key);
        } catch (Exception e) {
            return 0L;
        }
    }

    private static String nvl(String s) {
        return s == null ? StringUtils.EMPTY : s;
    }
}
