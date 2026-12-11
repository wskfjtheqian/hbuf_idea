# Hbuf IntelliJ 插件

## 将生成的代码插入项目文件

1. 打开 `.hbuf` 文件的 **Generate Code** 页签，选择 `data` 声明和所需的 Operations。
2. 点击 **Settings…**，在 **New Files** 或 **Existing Files** 分组填写目标路径。项目内的 `.hbuf` 文件共用一套路径规则，留空的产物会跳过。
3. Vue ListPage、Vue InfoPage 和 Go Server 创建新文件。Hbuf Server、Manage、Power、Id、Vue Router 和 Vue Lang 按现有文件结构合并。SQL 追加到现有文件末尾。
4. 点击 **Insert Code…**，核对待创建或修改的文件，再确认写入。整个操作可以一次撤销。

创建新文件时会一并创建缺少的目录。目标路径已有文件时，整批操作会停止。Go Server 写入同包的新文件时，会复用同包已有的实现和类型，只生成缺少的方法和必要的导入。

合并 Hbuf Server 时，新 RPC 从现有最大 ID 继续编号，新增请求和响应类型放在文件末尾。Go Manage 的新方法追加到现有文件末尾，缺少的导入补到导入区。确认窗口列出保留的同名方法和类型。

Power 合并到目标文件的 `Power` 或 `AdminPower` 枚举，Id 合并到 `IdType`。同名枚举项保留原值，新枚举项从现有最大 ID 加一开始编号。

Vue Router 追加到现有路由数组。同名路由保留原定义，并在其子路由数组里补充缺少的项。同一层级的同路径路由也保留原定义。Vue Lang 递归合并 JSON 键，保留已有值。目标文件已有 `nav` 对象时，语言项合并到该对象。

例如，Vue ListPage 路径 `manage/src/views/${goPackage}/${dataName}ListView.vue` 会为 `package go = "activity"` 中的 `data ActivityRecord` 创建 `manage/src/views/activity/ActivityRecordListView.vue`。同一个 `.hbuf` 中的不同数据声明可以共用这条规则。

| 路径变量 | 值 |
| --- | --- |
| `${file}` | 当前 Hbuf 文件名，去掉最后的 `.hbuf`。例如 `activity.manage`。 |
| `${fileName}` | 当前 Hbuf 文件的完整名称，例如 `activity.manage.hbuf`。 |
| `${dataName}` | 当前选中的 `data` 声明名，例如 `ActivityRecord`。 |
| `${goPackage}` | 当前文件的 `package go` 值。其他语言可用相同写法，例如 `${tsPackage}`。 |
| `${goPackagePath}` | 把包名中的 `.` 转成目录分隔符。例如 `billing.api` 变为 `billing/api`。 |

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
