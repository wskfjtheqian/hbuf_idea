# Hbuf IntelliJ 插件

## 通过 MCP 生成代码

Hbuf 插件把 **Generate Code** 面板使用的生成器暴露为 MCP 工具 `hbuf_generate_code`。工具读取当前项目里的 `.hbuf` 文件和指定的 `data` 声明，并返回生成的源码。

### 构建与安装

用 JDK 17 运行 Gradle。构建默认使用 `/opt/idea` 下的 IntelliJ IDEA 2026.2 SDK，直接运行 `./gradlew buildPlugin` 即可。IDEA 安装在其他位置时，用 `-PmcpIdePath` 指定安装目录。macOS 上使用应用包里的 `Contents` 目录。

```bash
./gradlew buildPlugin -PmcpIdePath=/path/to/idea
```

在 IDEA 的 **Settings → Plugins → Install Plugin from Disk** 中，安装 `build/distributions` 下的 `hbuf_idea-*.zip`，然后重启 IDEA。启用 [IDEA MCP Server](https://www.jetbrains.com/help/idea/mcp-server.html)，连接 AI 客户端并刷新其工具列表。

插件的最低支持版本是 IntelliJ IDEA 2026.2。

### 调用示例

假设 IDEA 中打开的项目是 `/home/dev/demo`。在项目下创建 `schema/user.hbuf`。

```hbuf
package go = "sample"

// 用户表
data User {
    // 用户 ID
    [db: key="true"] int64 id = 1

    // 用户名
    string name = 2
}
```

#### 在 AI 客户端调用

连接 IDEA 的 MCP Server 后，向 AI 发送：

> 请调用 `hbuf_generate_code`，为 `/home/dev/demo` 项目中 `schema/user.hbuf` 的 `User` 生成 SQL，并显示生成的建表语句。

#### 直接发送 MCP 请求

已连接的 MCP 客户端发送以下 `tools/call` 请求。`projectPath` 填 IDEA 中打开的项目的绝对路径，`file` 填相对于项目的文件路径。

```json
{
  "jsonrpc": "2.0",
  "id": 1,
  "method": "tools/call",
  "params": {
    "name": "hbuf_generate_code",
    "arguments": {
      "projectPath": "/home/dev/demo",
      "file": "schema/user.hbuf",
      "dataName": "User",
      "targets": ["sql"]
    }
  }
}
```

返回结果中的 `result.structuredContent` 如下。`content` 是生成的 SQL 文本，可以直接读取该字段。工具调用会返回源码，项目文件由调用方按需写入。

```json
{
  "artifacts": [
    {
      "kind": "sql",
      "language": "sql",
      "content": "create table _user(\n    id BIGINT NOT NULL DEFAULT 0 comment '用户 ID',\n    name VARCHAR(200) NULL comment '用户名',\n    delete_time timestamp(3)         null comment '删除时间',\n    is_deleted  tinyint(1) default 0 not null comment '是否删除',\n    primary key (id)\n) comment '用户表';\n"
    }
  ]
}
```

#### 同时生成 Go 服务端和 SQL

将请求中的 `params.arguments` 替换为：

```json
{
  "projectPath": "/home/dev/demo",
  "file": "schema/user.hbuf",
  "dataName": "User",
  "targets": ["go_server", "sql"],
  "operations": ["list", "get"]
}
```

返回的 `artifacts` 包含 Go 和 SQL 两份源码。Go 服务端包含列表和查询方法。

| 参数 | 含义 |
| --- | --- |
| `projectPath` | IDEA 中打开的项目绝对路径。 |
| `file` | 相对于项目的 `.hbuf` 文件路径。必填。 |
| `dataName` | 文件中的 `data` 声明名，区分大小写。必填。 |
| `targets` | 产物类型，可选。`hbuf_server`、`hbuf_manage`、`hbuf_power`、`hbuf_id`、`go_server`、`go_manage`、`vue_list`、`vue_info`、`vue_route`、`vue_lang`、`sql`。省略时生成全部类型。 |
| `operations` | 操作，可选。`list`、`export`、`add`、`get`、`set`、`del`、`status`。省略时启用全部操作，传入 `[]` 时不启用可选操作。 |
