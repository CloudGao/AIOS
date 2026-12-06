# 声明小程序数据读写

宿主 `miniapp.catalog` 的 data_access.api_version>=2 支持后台数据契约。manifest 增加 data_access 数组（最多16项）和 data_entry（包内相对路径的 .js 文件，例如 data-access.js）；发布验证文件存在，更新和回滚随版本切换。旧程序正常打开，但只有声明独立数据入口后助手才可后台读写。

```json
{"name":"notes.create","mode":"write","input_schema":{"type":"object","properties":{"text":{"type":"string","maxLength":2000}},"required":["text"],"additionalProperties":false},"output_schema":{"type":"object","properties":{"id":{"type":"string","maxLength":100}},"required":["id"],"additionalProperties":false}}
```

name 为小写字母开头，之后小写字母/数字/下划线/点，总长最多64；mode 为 read 或 write。每项必须有 input_schema/output_schema，输入根类型必须是 object。支持的 schema 子集：

- object：必填 properties、additionalProperties:false，可选 required；最多32个字段，字段名以字母开头，仅字母数字下划线，最多64字符。
- string：必须声明 maxLength，0–8192，按 Unicode 码点计数。
- array：必须声明 items 和 maxItems，0–200。
- integer（JavaScript 安全整数）、number（有限值）、boolean、null：只有 type。

递归最多6层。未知关键字拒绝，不支持 $ref、组合 schema、任意额外属性等。声明、输入、回执各最多16KiB UTF-8；从源码 install 时 manifest 文件仍有8KiB上限。文本说明无需塞入 schema。列表操作应由应用实现过滤、分页和明确 next_offset，避免一次返回整个数据库。

data_entry 由宿主在不展示界面的执行上下文中加载，提供 `ling.data.background=true` 和 `ling.data.register`，无需加载 ling.js。使用与界面完全相同的数据库名和版本，等数据库初始化完成再注册全部声明操作。入口不得依赖页面 DOM、界面函数、用户点击或可见性：

```javascript
ling.data.register({
  'notes.create': async (args, {requestId}) => {
    // 在同一 IndexedDB 事务内校验、按 requestId 去重并保存；等待 oncomplete。
    const record = await saveNoteOnce(requestId, args.text);
    return {id: record.id};
  },
  'notes.list': async args => await queryNotes(args)
});
```

上述函数是应用自己实现的业务逻辑，不是 SDK 内置 CRUD。所有注册操作需在 manifest 声明对应 mode/schema。read 处理函数遵守只读契约；宿主隔离应用和声明入口，不能证明任意网页 JS 的业务纯度。不要在数据操作中附带未授权发送、支付或系统权限动作。

原生执行器按请求启动，同一 Profile/Origin 访问原 IndexedDB/localStorage，按应用串行、全局最多两个上下文，不依赖 document.hidden 或网页轮询。处理函数返回纯 JSON，等待事务完成后才 resolve。抛错、序列化失败或执行器退出可能发生在提交后，已领取请求保守标为 outcome_unknown。整个执行上下文45秒上限，空闲立即销毁；短时唤醒锁支持锁屏执行。不能启动脱离函数生命周期的后台写入，不把超时当事务回滚。未知写入先查询记录；稳定 requestId 去重与业务变更应在同一事务提交，界面编辑仍需乐观修订等并发控制。

后台入口只允许加载本包脚本，禁止网络、外链、文件访问、原生界面和其他 ling.call 能力。页面可共享数据函数，但不要注册自己的领取循环。成功回执后宿主向已打开页面发送 window 的 lingdatachange 事件，页面监听它及 visibilitychange 刷新查询。

关闭界面不影响执行；进程死亡不会重新领取已执行请求。队列15分钟过期，更新后的旧请求不会进入新版本。不在助手请求时修改业务源码或拼接 eval。既有 IndexedDB 无需迁移到平台数据库。验收覆盖关闭界面/锁屏读写、再开界面读取、同库并发、幂等、失败后查询、超时/进程回收、版本切换及语言切换；只发布成功不能宣称这些已验证。
