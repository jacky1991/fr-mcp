# FineReport MCP（com.fr.plugin.frmcp）

把 FineReport 服务端的报表模板安全地暴露为 [MCP](https://modelcontextprotocol.io)（Model Context Protocol）工具，供外部 AI 客户端（Claude / ChatGPT 桌面端、ZCode 等）调用。所有操作以调用者自身的平台身份执行——能访问哪些模板，与该用户在决策平台里的授权完全一致。

## 工具面

| 工具 | 作用 |
|---|---|
| `list_templates` | 列出当前用户有权限访问的数据模板清单（仅 .cpt/.cptx），keyword 可选过滤 |
| `get_template_params` | 查询模板参数定义（名称/类型/默认值），执行前必调 |
| `run_template` | 执行模板并返回纯数据（行矩阵，忽略样式），支持参数与行数上限 |
| `list_template_datasets` | 列出模板内数据集（名称/类型） |
| `get_dataset_columns` | 查询数据集字段名 |
| `get_dataset_data` | 执行数据集返回前几行数据（不必跑整个模板），params 可选 |

`.frm` 表单与 `.fvs` 大屏不产生纯数据，不在清单内，调用也会被明确拒绝。

## 凭据

1. **长期 API 密钥（推荐）**：决策平台右上角用户菜单 →「账号设置」→「API 密钥（MCP）」自助生成；明文仅创建时显示一次，服务端只存 SHA-256；客户端以请求头 `X-API-Key: <明文>` 携带。管理备份页：`GET /webroot/decision/view/report?op=frmcp_keys_console`
2. **平台登录 token**：`POST /webroot/decision/login {username,password,validity}` 取 `data.accessToken`，以 `fine_auth_token` query 参数或 `Authorization: Bearer` 携带（1 小时有效期，需定期重登换取）

## 端点

| 通道 | URL | 说明 |
|---|---|---|
| op=（推荐） | `POST {host}/webroot/decision/view/report?op=frmcp_mcp` | 无/坏凭据回结构化 JSON-RPC -32001；X-API-Key 仅此通道可用 |
| decision | `POST {host}/webroot/decision/frmcp/mcp` | 带有效登录 token 的常规调用 |

## MCP 客户端配置示例（Streamable HTTP）

```json
{
  "mcpServers": {
    "fr-report": {
      "type": "http",
      "url": "http://<host>:<port>/webroot/decision/view/report?op=frmcp_mcp",
      "headers": { "X-API-Key": "frmcp_xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx" }
    }
  }
}
```

本服务为普通 JSON 响应（MCP 规范允许），无 SSE 推送；协议版本回显客户端请求值。

## 权限语义

工具面是闭合的：**能运行/查询的模板 = `list_templates` 列出的模板**。清单与执行权限门同源，来自两个平台授权体系——管理系统「目录」授权分配的报表条目，以及报表文件的权限配置；两者任一覆盖即可。零授权用户清单为空，且所有执行被拒绝。`run_template` / `get_template_params` / 数据集工具对清单外路径统一返回 -32001。

## 护栏

- 模板执行与数据集执行共用全局并发上限 2
- `run_template` maxRows 上限 1000、timeoutSeconds 上限 120；`get_dataset_data` maxRows 上限 100；截断在返回里明示
- API 密钥只存 SHA-256，明文仅创建时返回一次；删除即刻失效

## 构建 / 部署

依赖本机 FineReport 11 环境的 jar 作编译期依赖（不随源码分发）：

```bash
./gradlew :mcp:build -PmcpFrInstallDir=/path/to/FineReport11   # 编译（路径也可写入 ~/.gradle/gradle.properties）
./gradlew :mcp:devDeploy -PmcpFrInstallDir=/path/to/FineReport11  # 部署到该环境的插件目录
./gradlew :mcp:zip -PmcpFrInstallDir=/path/to/FineReport11        # 产物 mcp/install/com.fr.plugin.frmcp-<版本>.zip
```

Java 改动需重启 FineReport 服务生效。安装包也可在 FineReport 管理系统「插件管理」中直接安装。

## 已知限制

- `run_template` 的 XLSX 结果由内置极简读取器解析：日期序列号不换算、富文本串拼接为纯文本
- 导出格式固定 format=excel；如需更干净的数据可对数据集用 `get_dataset_data`
- 数据集执行无服务端超时（外层靠 MCP 客户端请求超时）
- 会话有效期受平台并发登录策略影响

## 声明

本项目是社区第三方插件，与帆软软件有限公司无隶属或背书关系；FineReport 及相关名称为其权利人的商标，此处仅作兼容性指名使用。使用本插件需自行持有 FineReport 的合法授权。

## License

[MIT](./LICENSE)
