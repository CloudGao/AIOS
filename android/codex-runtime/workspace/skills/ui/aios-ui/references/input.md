# 输入、坐标与观察凭据

## 观察与输入的完整例子

```json
{"operation":"tree","arguments":{"session_id":"实际会话ID"}}
```

默认读取返回 elements、context、width、height、coordinate_space 和 observation_id。元素包含 ref、role、原文、有效动作和必要状态；不可操作的正文同样保留。优先使用真实返回且支持 tap 的 ref：

```json
{"operation":"tap","arguments":{"session_id":"实际会话ID","observation_id":"刚才返回的原值","ref":"实际返回的ref"}}
```

ref 与 x/y 互斥，仅支持 tap、double_tap、long_press；执行层复核原目标并定位，不猜引用编号。文字输入仍先点击输入框再用新观察执行 text。截图没有元素引用。

必要时也可以使用树原始 bounds 或截图坐标。确定目标后：

```json
{"operation":"tap","arguments":{"session_id":"同一个实际会话ID","observation_id":"刚才返回的原值","x":100,"y":200}}
```

示例中的 ID、凭据和示范坐标 100/200 必须替换为真实观察值；x/y 为整数。新回执前后台都提供 observation_id，同时兼容旧 observation_token；旧会话只返回 observation_token 时，可原样用该字段提交。不得猜测凭据、从另一会话借用，或同时发送互相矛盾的别名。

每次输入都会消费旧观察凭据。下一次输入必须依据新的有效观察：优先使用输入回执附带的 observation；没有有效新观察时才调用 tree/screenshot，再决定动作。status 不产生凭据。只读观察和状态不等于执行成功。

## 坐标

坐标属于本次 observation_id：截图 coordinate_space=image_pixels，width/height 与实际发送图片一致，直接取图像坐标，宿主映射到 display_width/display_height，模型禁止再缩放。树 coordinate_space=display_pixels，直接取 bounds 内部中心；bounds_valid=false、不可见、零面积节点不能作为目标。不混用树与截图凭据、尺寸、坐标；不猜底部按钮高度，超界重新观察。

旋转、分辨率变化、页面变化或恢复后重新观察。screenshot 返回 observation_pending 时，只重读观察；没有拿到图片和凭据前不要输入。

## 输入操作参数

所有输入都携带 session_id 和最新 observation_id（或旧 observation_token）。

| operation | 其他 arguments |
| --- | --- |
| tap / long_press | x、y，整数 |
| double_tap | x、y；interval_ms 可选（40–300，默认120）。这是一次原子双击，不拆成两轮 tap |
| swipe | x1、y1、x2、y2，整数；duration_ms 可选（100–5000） |
| gesture | pointers（1–3个，每个含唯一 id 和2–32个 `[x,y]` 路径点）、duration_ms（100–5000）；hold_ms 可选（0–3000）。用于持续按住拖动、双指缩放/旋转和三指轨迹 |
| text | text；replace 可选，默认追加。前台需先聚焦非密码输入框 |
| back | 无 |

create、launch、pause、resume、handover、close、retention 是会话操作；不可拿它们绕过用户接管。create 需 package/mode；其余需 session_id。后台 session limit、应用占用、权限交接要按实际状态处理。

普通滚动或翻页使用 swipe；必须保持同一次接触的排序拖动使用单指 gesture；缩放或旋转使用两条同时开始和结束的路径。系统返回优先 back，应用侧栏才从内容边缘向内 swipe。Home、最近任务和通知栏当前没有此工具的授权语义，不用坐标手势冒充。未知字段、重复 pointer id、越界点和不支持的时长会在输入前拒绝，不能改名猜参数。



## 精简树与局部查询

首次 tree 不传 observation_id，读取真实当前页面。默认 format=compact、limit=80、text_limit=240。保留原文与 Unicode/RTL 顺序，不翻译 APP 内容。elements 是本页结果，context 是定位上下文；parent 指向语义父元素，window 区分窗口。actions 说明可用输入，未提供动作的文字不是按钮。

对同一快照补查，携带真实 session_id 与 observation_id：

- query="退款"：按原始文字、描述、提示、状态和控件 ID 的字面包含检索，不是模型语义搜索。
- scope_ref="实际返回的ref"：只读取该元素及子树；可与 query 合用。
- offset=上次 next_offset、limit=80：按同一 query/scope_ref 继续分页。
- text_limit=2000：展开较长原文；32–8000，单元素和整次响应仍有预算，检查 text_truncated。

snapshot_only=true 表示查询的是已观察内容，不是新的页面验证；不会刷新 captured_at_elapsed_ms 或延长60秒有效期。输入消费观察、截图替换观察、用户接管或租约失效后不能再展开旧快照。需要确认最新结果时，不携带 observation_id 重新 tree。

source_truncated=true 表示设备采样已到节点/深度上限，后续分页不能找回未采集部分；truncated/next_offset 表示当前查询还有结果。文本截断单独在元素 text_truncated 中列明。不得把预算内未出现的元素视为不存在；可以限定区域、检索、滚动后重新观察，或者按需截图。

format=raw 返回原有有界 windows 树，仅用于排查语义缺失；不能与筛选/分页参数同时使用，不代表无限完整树，也不会把原始控件 ID 变成 ref。坐标输入仍遵循本次观察的有效边界。
