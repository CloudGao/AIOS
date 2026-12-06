---
name: aios-scheduler
description: Manage event/time-triggered phone assistant tasks, their rules, results and preemption; also manage existing WorkManager JavaScript schedules.
---

# AIOS 定时任务

AIOS 已提供 **WorkManager + JavaScriptEngine** 定时任务模块。使用现有入口提交调度规则和 JS 小程序；不要自行猜测执行框架，或用会话 sleep、JS 定时循环、电脑计划任务代替手机端持久化任务。

## 发现与入口

1. 通过 `aios_automation_action` 调用 `{"action":"status","arguments":{}}`，检查手机支持和授权。action 去掉 automation. 前缀。
2. 阅读 [接口与 JS API](references/api.md)，只使用文档列出的 JS 能力。该环境不是 Node.js 或浏览器；没有直接网络、文件、DOM、shell 或任意 Android API。
3. 新建程序前调用 `automation.validate` 校验语法，再调用 `automation.create`。更新先读取当前版本，使用 `expected_revision`。
4. 提交后 `automation.get` 确认已保存、启用状态、`next_at` 和 `scheduling_state`；`scheduled` 表示已交给 WorkManager，不表示已经运行。用 `automation.runs` 验证真实结果。

工具不可用或服务离线时报告实际错误，不运行电脑 CLI、ADB、Windows 计划任务或另一套定时器。

## 必须保留的语义

- `job_key` 表示一个稳定目标。重试创建复用该 key；已存在时返回当前任务，不会覆盖用户修改。已删除 key 永久拒绝恢复。
- 不把用户暂停当成待修复状态。编辑保留暂停；只有用户要求恢复时调用 resume。
- WorkManager 不保证准点。间隔至少 15 分钟；daily/weekly 明确保存 IANA 时区。错过多个周期合并执行，不承诺后台高频运行或精确闹钟。
- `run` 是一次手动执行，不改变暂停状态或下次计划；复用它的 `request_id` 防止重复执行。
- 每次运行最大 30 秒、独立沙箱。执行与状态写入可能被中断，不能承诺外部操作严格执行一次。当前开放的 AIOS 能力均为只读。
- 手机端 AIOS → **定时任务** 可以查看程序、调度、日志和结果，也能暂停、恢复、编辑、删除。

不要把本 Skill 当作后台服务；真正执行的是手机模块，提交后不要求本次 LLM 会话在线。
## 事件或时间触发的助手任务

使用 `aios_automation_action` 的 `rule.*` 与 `execution.*` 接口。它们启动真实手机 Codex，不是 JS 程序。用户明确要求自动化后才创建；保存后回显条件、允许能力及启用状态。

示例：

```json
{"action":"rule.create","arguments":{"id":"user-battery-on-power","title":"接电源后检查电量","instruction":"读取实际电量并报告，不修改设置。","trigger":{"type":"event","topic":"android.intent.action.ACTION_POWER_CONNECTED"},"resource_mode":"headless","max_screens":0,"priority":0,"capabilities":["battery.read"]}}
```

- 事件主题支持既有 `notification.posted`、`notification.removed`、系统广播及 Context/Workspace/已开启的数据流；`trigger.equals` 是严格字段相等匹配，例如 `{"package":"实际包名"}`。通知携带 title/text，`content_truncated=true` 时不可当作完整消息。
- 时间条件：`{"type":"time","schedule":{"kind":"daily","time":"09:00","zone":"Asia/Hong_Kong"}}`；once、interval、weekly 沿用下文 Schedule 契约。
- `capabilities` 必须是任务实际需要的明确能力，例如 `battery.read`、`workspace.task.create`、`ui.action`。不允许通配授权、后台规则修改授权或任意 shell。用户确认外部写入仍使用原生介入。
- `resource_mode` 为 headless 或 screen。后台无屏最多五个；有屏总量四，调度池保底一屏，另外三屏用户优先。单任务 max_screens 最多四。被抢占会暂停并在资源可用时续用原会话。
- `rule.list/get` 查看真实规则；update 必须提供完整定义和 expected_revision。pause/resume/delete 使用 id 和 expected_revision；编辑不恢复暂停。create 重试必须复用 id。
- `execution.list` 可带 rule_id，`execution.get` 带执行 id；pause/resume/cancel 控制一次执行。结果未知不能直接 resume 或重复创建执行。
- `assistant.status` 查询配额和占用；`rule.sources` 查询设备事件发布与通知监听状态。
- 默认每规则串行，重复事件去重，下一条新事件生成新实例。queue_limit 默认30，event_ttl_ms 默认一天，cooldown_ms 默认0。队列溢出和事件过期可查，不宣称已处理。
- 不承诺精确时间。未匹配、等待资源、准备、运行、等待用户、暂停、未知结果和完成是不同状态。不能把 ready、已提交或模型片段当成功。

通知 trigger 支持 conditions 数组，每项 field=title/text、op=contains/not_contains/equals/starts_with/ends_with、value、ignore_case（默认 true），condition_mode=all/any。本地过滤通过才调用模型；最多 20 条、每值 500 字符。缺失字段不匹配，截断字段不能证明排除/相等/后缀。context_mode 默认 fresh，每次触发全新上下文；用户明确要求或选择 screen_policy=retain 时使用 rule 复用规则会话。同一次执行恢复仍使用原上下文。执行结果在自动化记录查看，不进入普通会话列表。

## 定时任务的页面连续性选择

AI 根据任务目标自行选择规则的 screen_policy，不要求用户例行选择：

- recreate（默认）：每次可从应用入口重新到达目标，如签到、查询。任务运行/等待介入时不因没有输入而回收；成功结束后闲置十分钟释放，资源紧张或下一独立执行时可提前释放。下次 list 后按实际归属创建新屏，不依赖旧 session_id、观察令牌或坐标。
- retain：后续步骤依赖当前草稿、滚动位置、弹窗或等待结果。使用 resource_mode=screen、capabilities 包含 ui.action、screen_policy=retain；宿主自动设 context_mode=rule。同规则后续执行继承原屏与原线程，继续占用 max_screens 配额，不会因闲置或其他后台任务抢占而关闭。instruction 写明依赖的状态、下一步和何时可释放。不要无条件 launch、close/create、返回首页破坏现场。

若“稍后继续”指的是本次对话已经打开的页面，先 list 并确认原现场，创建 retain 规则后调用 rule.bind_screen：
{"id":"实际规则ID","expected_revision":创建返回版本,"session_ids":["本线程实际活动屏幕ID"]}
再 rule.get 核实 screen_context.state=retained 和 session_ids。绑定后该屏交给规则管理，本轮不要继续输入；首次触发由宿主将屏幕绑定到独立的定时线程。不能绑定其他会话、主屏或已被用户接管的屏幕。仅写 instruction 不等于完成绑定。绑定失败明确报告，不声称下次会恢复原位置。

定时执行首次使用屏幕，先 list，再 tree/screenshot，确认仍是预期页面。即使同一个 session_id，应用也可能重建；旧坐标、观察令牌无效。现场可可靠重建且没有丢失草稿/重复外部动作风险时才恢复。需要本次成功后不再保留时，调用 aios_ui_action retention，arguments={"session_id":"实际ID","retention":"idle"}；对定时任务作用于本次执行的全部屏幕。必要时随后 close。规则后续新执行仍按原 screen_policy 运行。不能将 recreate 规则临时升级为 retain；须在正常对话修改规则。

rule.get 的 screen_context.state 为 retained/in_use/lost/releasing；没有记录表示无跨次现场。lost 表示用户关闭/接管、服务重启或屏幕实际消失，宿主会暂停续接，不偷偷重建。只有用户明确放弃旧现场后，正常对话才调用 rule.reset_screen（id、expected_revision）；有执行活动或结果未知时先处理执行状态。释放经过底层确认后清除记录，之后可按需 execution.resume，不能用恢复来绕过 lost。暂停/删除规则、取消执行、撤权优先于保留；恢复规则不能恢复已经释放的页面。

普通对话稍后继续原页面，可用 aios_ui_action retention（retain/idle）控制本线程的活动虚拟屏；这不是定时器。结束现场依赖时切回 idle 或 close。不得用循环、假操作、持续模型调用维持屏幕。仅在现场是否可重建确实影响任务且无法判断时询问用户；说明使用当前沟通语言。


## 主动跟进：已授权任务的后续步骤

用户交代的任务当前能完成就继续完成；确实需要等待时间、网络或后台结果，且用户请求包含后续推进时，用 `followup.create` 登记。不要用普通回复承诺稍后处理而不保存记录，不要把兴趣探索、推测需求或用户已取消的事建成跟进。已有任务授权不必反复询问；外部发送、购买、删除等不得超出原授权。

入口仍为 `aios_automation_action`。只在普通用户会话创建；来源线程和原始用户轮次由宿主绑定，模型不能指定。执行时宿主重新读取原始用户请求和有界最近消息，附带当前任务快照、指定依赖的真实回执；历史缺失不假装已读。任务摘要不是外部操作成功证据。

创建示例（示例 ID 必须替换为本次稳定 ID，重试复用）：
```json
{"action":"followup.create","arguments":{"id":"followup-user-task-unique","title":"网络恢复后继续查资料","goal":"完成用户已经要求的资料查询并保存结论","completion":"引用已打开来源并交付结论","source_quote":"用户实际要求继续处理的原话","authorization_scope":"查询公开资料并保存本地结论；没有授权对外发送","next_step":"网络恢复后继续查阅缺少的资料","condition":{"kind":"network"},"capabilities":[],"resource_mode":"headless"}}
```

- 必填 id/title/goal/completion/source_quote/authorization_scope/next_step/capabilities。capabilities 只列实际必要的具体手机能力，不允许 automation.* 通配或后台修改授权。可按任务需要列入 workspace 的只读检索能力。网页工具沿用原运行时策略。
- condition.kind=time（默认）、network（系统验证联网）、assistant_execution（指定真实执行 id）、program_run（指定真实 JS 运行 id）。指定依赖未结束不会调用模型；未知结果只提供核查线索，不允许重做原副作用。
- next_check_at 可指定 epoch 毫秒；默认当前时间加全局间隔。后台非精确定时；普通跟进默认08:00–22:00，allow_night 仅在用户明确约定夜间执行时设置 true。
- resource_mode=headless/screen、max_screens、screen_policy 复用现有规则。依赖原页面时选 retain，并用既有 rule.bind_screen 绑定实际自有页面；不能仅靠文字声称保存了现场。
- `followup.get` 带 id；`followup.list/status` 查看任务与全局执行次数额度。保存后必须检查返回记录和启用状态再承诺跟进。
- `followup.pause/resume/cancel/check` 带 id、expected_revision。check 只提前进行本地条件检查，不绕过等待条件、夜间、全局关闭、额度或未知结果。pause/cancel 会停止排队及运行步骤；用户在普通会话说停止时，同步取消对应跟进，不能只停止当前轮。
- `followup.answer` 带 id、expected_revision、answer；只处理 needs_user 的问题，不能扩大能力授权。`followup.configure` 带 expected_revision，可设置 enabled、interval_minutes=30/60、daily_runs=1..48；仅按用户明确的设置要求修改。次数额度不是 token 或费用硬上限。
- 本次独立跟进执行的最后一个工具调用必须为 `followup.report`，state 为 completed/waiting/progress/needs_user，并包含 summary/evidence。completed 必须实际核验完成标准；其他状态还需 next_step。waiting/progress 可带 condition 和 next_check_at；needs_user 必须带 question。
- report 由当前真实线程绑定，不传其他任务 id。报告后不再调用工具或创建持续 goal，直接结束本轮。报告只暂存，宿主确认原生轮次成功、工具回执已落盘后才提交任务状态。模型结束但漏报告进入待核查，不当作完成。
- waiting 无变化不通知，progress 安排有界续跑；只有完成、待决定或需核查才通知。没有事项时不调用模型。默认每日12个跟进执行，单次10分钟后停止待核查；次数预留在排队前持久化，中断不退款，同执行恢复不重复扣次数。
- 提交前失败最多三次退避；已提交后的失败、漏报告、外部结果未知不自动重试。需要核查时读取执行记录，不通过暂停/恢复绕过待核查状态。未知执行核验仍用 execution.resolve，明确完成或结束；不会自动重做外部动作。

待核查attention在实际验证完成后可调用followup.resolve，参数id、expected_revision、outcome=completed/cancelled、evidence；有活跃原生执行、屏幕租约、未落盘工具或未知写入时拒绝。未知结果先按execution.resolve流程核验。该接口只记录用户明确核实的结果，不重做任务。


## 连续决策与派生安排

`decision.context` 返回有界事项和执行结果，partial=true 时按需继续查询；不会创建或启动任务。
事件唤醒仍受原委托约束，可在当前有效后台执行内使用 `decision.plan`：`{"key":"next-check","at":毫秒时间戳,"note":"待关注的变化与下一步"}`。时间至少一分钟后、最多一年；同一原规则与 key 对应同一派生安排，更新需要无在途执行。派生安排继承原能力，不能扩大授权。`decision.cancel` 使用同一 key；已取消安排不可自动复活。原规则变更、暂停、删除或撤权使派生安排停止准入。需要保留页面的工作继续使用原有 screen continuity，不通过派生安排搬走原页面。已有 followup 应用 followup.report，而非 decision.plan。


### 与项目任务关联

followup.create 可传 workspace_task_id。关联事项必须 executor=ai/shared、未完成且 lifecycle=active；依赖未满足时保留登记但不执行。项目和任务仍为 Workspace 的唯一事实源，跟进提供执行回执。不要先把任务标为 done 再 report；由已提交成功回执投影完成状态。暂停或取消事项后不能派生新规则绕过。原 followup_id 已存在时先读取状态，未知写入先核查。完整字段见 [项目与日历](../aios-workspace/references/planner.md)。
