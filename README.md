# Hbuf IntelliJ 插件

## 将生成的代码插入项目文件

1. 打开 `.hbuf` 文件的 **Generate Code** 页签，选择 `data` 声明和所需的 Operations。
2. 点击 **Settings…**，在 **New Files** 或 **Existing Files** 分组填写目标路径。项目内的 `.hbuf` 文件共用一套路径规则，留空的产物会跳过。
3. Vue ListPage、Vue InfoPage 和 Go Server 创建新文件。Hbuf Server、Manage、Power、Id、Vue Router 和 Vue Lang 按现有文件结构合并。SQL 将缺少的建表语句追加到现有文件末尾。
4. 点击 **Insert Code…**，在确认窗口查看实际文件差异，再确认写入。若生成后修改了 Hbuf 源文件，重新生成并确认。整个操作可以一次撤销。

创建新文件时会一并创建缺少的目录。已有文件与本次生成内容相同时跳过。目标路径存在不同内容，或 SQL 已有同名表且定义不同，整批操作会停止并报告冲突。Go Server 写入同包的新文件时，会复用同包已有的实现和类型，只生成缺少的方法和必要的导入。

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

## 项目自定义模板

在 **Generate Code → Settings… → Templates** 选择要覆盖的产物，例如 **Vue Router Code**，编辑其 Velocity 模板后保存。每个产物可单独配置。点击 **Restore Built-in** 或清空编辑框即可恢复内置模板。编辑框预填内置模板，便于沿用 `$dataName`、`$goPackage`、`$genGet` 等当前产物使用的变量。

插入路径和模板保存在当前项目的 `.idea/hbufCodeGeneration.xml`。Generate Code、`hbuf_generate_code` 和 `hbuf_insert_code` 都使用该项目的模板。IDEA 信任项目后可执行自定义模板。用于插入的自定义产物应保持相应的 Hbuf、Go、Vue、JSON 或 SQL 结构，以便预览、合并和确认。

没有 `[db:key="true"]` 的 Data 也可以生成代码。内置的行级 CRUD 产物只包含列表、新增和导出，SQL 生成普通表，自定义模板仍会收到所选操作的 `$genGet`、`$genSet` 等变量，可以用 `$hasDbKey` 判断是否有主键。

## 通过 MCP 生成和插入代码

Hbuf 插件把 **Generate Code** 面板使用的生成器暴露为 MCP 工具 `hbuf_generate_code`。工具读取当前项目里的 `.hbuf` 文件和指定的 `data` 声明，并返回生成的源码。

`hbuf_insert_code` 由插件直接生成和写入。AI 提供 Hbuf 文件、声明名和生成选项，目标路径从 **Generate Code → Settings…** 读取。IDEA 显示待写入的差异，确认后按 **Insert Code** 的规则创建或合并。结果中的 `files` 是已应用修改的路径，`pendingSaveFiles` 是仍需在 IDEA 保存的文件。在运行外部生成器或编译前，先保存这些文件。整批修改可以在 IDEA 中一次撤销。

### 构建与安装

IntelliJ IDEA 从 2026.2 起使用 Java 25。Gradle 可以用系统的 Java 17 或更新版本启动，编译时自动使用所选 IDEA 自带的 JBR。默认从 `/opt/idea` 读取 IDEA SDK。IDEA 安装在其他位置时，用 `-PmcpIdePath` 指定安装目录，macOS 请指向应用包里的 `Contents`。如果自带的 JBR 缺少 `javac`，Gradle 会查找本机安装的 JDK 25。

```bash
./gradlew check buildPlugin
```

在 IDEA 的 **Settings → Plugins → Install Plugin from Disk** 中，安装 `build/distributions` 下的 `hbuf_idea-*.zip`，然后重启 IDEA。启用 [IDEA MCP Server](https://www.jetbrains.com/help/idea/mcp-server.html)，连接 AI 客户端并刷新其工具列表。

插件声明支持 IntelliJ IDEA 2026.2 和 2026.3 系列（`262` 至 `263.*`）。`check` 会运行测试和 `verifyPlugin`。兼容性检查默认使用构建所用的 IDEA，也可以通过 `-PverificationIdePaths=/path/to/idea1,/path/to/idea2` 检查多套本地安装。

### 调用示例

假设 IDEA 中打开的项目是 `/home/dev/demo`。在项目下创建 `schema/user.hbuf`。

```hbuf
package go = "sample"

// 用户表
[db:get="self"; list="self"]
data User {
    // 用户 ID
    [db: key="true"] int64 id = 1

    // 用户名
    [db:] string name = 2
}
```

#### 在 AI 客户端调用

连接 IDEA 的 MCP Server 后，向 AI 发送：

> 请调用 `hbuf_generate_code`，为 `/home/dev/demo` 项目中 `schema/user.hbuf` 的 `User` 生成 SQL，并显示生成的建表语句。

需要插入时，先在 **Settings…** 配好目标路径，再向 AI 发送：

> 只调用 `hbuf_insert_code`，为 `/home/dev/demo` 项目中 `schema/user.hbuf` 的 `User` 插入 SQL，在 IDEA 中等待我确认。请报告工具返回的状态和写入路径。

直接发送 MCP 请求时，使用下方的参数，把 `params.name` 改为 `hbuf_insert_code`。该工具需要正在运行的桌面 IDEA 来显示确认窗口。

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
      "content": "create table user(\n    id BIGINT NOT NULL DEFAULT 0 comment '用户 ID',\n    name VARCHAR(200) NULL comment '用户名',\n    delete_time timestamp(3)         null comment '删除时间',\n    is_deleted  tinyint(1) default 0 not null comment '是否删除',\n    primary key (id)\n) comment '用户表';\n"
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

编译 Go 或 Vue 产物前，先用项目的 Hbuf 编译命令更新对应的 Go 和 TypeScript 派生文件。Go CRUD 和 Vue 页面依赖 Data 中的数据库与 UI 注解。生成 Go 导出时使用项目的 `ExportExcel`，对应 Data 需要定义导出字段。

| 参数 | 含义 |
| --- | --- |
| `projectPath` | IDEA 中打开的项目绝对路径。 |
| `file` | 相对于项目的 `.hbuf` 文件路径。必填。 |
| `dataName` | 文件中的 `data` 声明名，区分大小写。必填。 |
| `targets` | 产物类型，可选。`hbuf_server`、`hbuf_manage`、`hbuf_power`、`hbuf_id`、`go_server`、`go_manage`、`vue_list`、`vue_info`、`vue_route`、`vue_lang`、`sql`。省略时生成全部类型。 |
| `operations` | 操作，可选。`list`、`export`、`add`、`get`、`set`、`del`、`status`。省略时启用全部操作，传入 `[]` 时不启用可选操作。 |

Vue 列表页随 `list` 生成，详情页随 `get` 或 `add` 生成。新增使用独立的路由。详情页同时启用 `get` 和 `set` 时，才显示编辑操作。导出会生成共用的查询 Data，列表接口和权限仍由 `list` 控制。涉及主键的接口读取 Data 中 `[db:key="true"]` 的字段类型，SQL 列名使用 `[db:name]` 映射。

#### 从 Data 到活动签到规则管理

以 `/home/dev/1.e3game/server_dev` 为例。在桌面 IDEA 中打开这个项目，接好 MCP。若迁移文件尚未创建，先创建空的 `server/sql/activity_sign_in_rule.sql`，再在 **Generate Code → Settings…** 配置目标路径。

| 产物类型 | 目标路径 |
| --- | --- |
| `hbuf_server` | `hbuf/${goPackage}.hbuf` |
| `hbuf_manage` | `hbuf/${goPackage}.manage.hbuf` |
| `hbuf_power` | `hbuf/power.hbuf` |
| `hbuf_id` | `hbuf/id.hbuf` |
| `go_server` | `server/internal/${goPackage}/internal/server/internal/${dataName}.go` |
| `go_manage` | `server/internal/${goPackage}/internal/manage/internal/handler.go` |
| `vue_list` | `manage/src/views/${goPackage}/${dataName}ListView.vue` |
| `vue_info` | `manage/src/views/${goPackage}/${dataName}InfoView.vue` |
| `vue_route` | `manage/src/router/index.ts` |
| `vue_lang` | `manage/src/lang/zh-cn.json` |
| `sql` | `server/sql/activity_sign_in_rule.sql` |

**可复制给 AI 的完整提示词**

````text
在 server_dev 实现活动签到规则管理，支持列表、详情、新增、编辑和启停。
列表按名称和状态筛选，按排序值升序分页。状态 0（禁用）是有效筛选值。
名称去掉首尾空白后必须有值，排序不能小于 0。
新规则默认禁用，普通编辑只改名称和排序，状态由启停操作更新。

1. 在 hbuf/activity.hbuf 添加并保存下方声明。沿用文件已有的 package go = "activity" 和 public.hbuf 导入，保留其他声明和字段编号。

```hbuf
// 活动签到规则
[ui:table="true"; form="true"]
[db:insert="self"; change="self"; get="self"; list="self"]
data ActivitySignInRule {
    // 规则 ID
    [db:name="id"; key="true"]
    [ui:table="text"; form="number"; onlyRead="true"]
    [lang:zhCn="规则 ID"]
    int64? sign_in_rule_id = 1

    // 规则名称
    [db:]
    [ui:table="text"; form="text"]
    [lang:zhCn="规则名称"]
    string? name = 2

    // 排序
    [db:]
    [ui:table="text"; form="number"]
    [lang:zhCn="排序"]
    int32? sort = 3

    // 状态
    [db:]
    [ui:table="tag"; form="menu"; onlyRead="true"]
    [lang:zhCn="状态"]
    Status? status = 4

    // 创建时间
    [db:]
    [ui:onlyRead="true"]
    [lang:zhCn="创建时间"]
    date? create_time = 5
}
```

2. 保存后调用一次 hbuf_insert_code，使用项目设置里的路径，等待我在 IDEA 里确认。以下是完整的 MCP 请求。

```json
{
  "jsonrpc": "2.0",
  "id": 2,
  "method": "tools/call",
  "params": {
    "name": "hbuf_insert_code",
    "arguments": {
      "projectPath": "/home/dev/1.e3game/server_dev",
      "file": "hbuf/activity.hbuf",
      "dataName": "ActivitySignInRule",
      "targets": [
        "hbuf_server", "hbuf_manage", "hbuf_power", "hbuf_id",
        "go_server", "go_manage", "vue_list", "vue_info", "vue_route", "vue_lang", "sql"
      ],
      "operations": ["list", "get", "add", "set", "status"]
    }
  }
}
```

工具返回 inserted 时，记录 files 里的写入路径。工具返回 no_changes 时，沿用已有结果。
若 pendingSaveFiles 非空，列出路径，等我在 IDEA 保存后再执行外部命令。
遇到取消、冲突、错误或没有配置目标路径时，报告结果，等我处理后再继续。

3. 用 build_hbuf.sh 中的 Go 和管理端 TypeScript 两条生成命令更新 server/pkg/hbuf 和 manage/src/hbuf，再补齐业务代码。
   - 核对新增方法是否使用生成的 IdTypeActivitySignInRuleId，以及项目中的编号分配规则。
   - 在 Go 服务端落实新增默认禁用、名称和排序校验，补齐列表筛选与分页。
   - 核对管理端 RPC 绑定和 AdminPower 权限，复用已有绑定，补齐缺少的处理逻辑。
   - 将 Vue 列表的名称和状态筛选传给接口，补齐表单校验、保存后的列表刷新和启停反馈。
   - 保留已有实现和用户修改。必须修改生成块时，列出原因和最小改动，等我确认。

4. 验证业务行为。
   - 如果补齐业务时调整了 Hbuf 请求定义，再更新一次相关派生代码。
   - 核对 SQL 的 activity_sign_in_rule 表名和字段定义是否与生成的 Go DbName() 及结构体一致。数据库迁移留待确认后执行。
   - 在 server 运行 go test ./internal/activity/...，在 manage 运行 yarn build。
   - 报告修改的文件、补齐的业务规则、验证结果和剩余问题。
````
