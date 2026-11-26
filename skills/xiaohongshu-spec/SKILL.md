---
name: xiaohongshu-spec
description: 撰写或修改小红书图文笔记文案时使用。覆盖封面标题、正文结构、emoji 节奏、标签策略。用户提到"小红书、笔记、种草、图文、薯"等词时触发。
---

# 小红书笔记规范

## 流程

1. **定笔记类型**：干货教程 / 经验复盘 / 清单合集 / 测评对比，选一种。
2. **出大纲**：写入 `outline.md`（封面标题候选 3 个 + 正文骨架 + 标签组）。set_phase(DRAFT)。
3. **成稿**：写入 `draft.md`，遵循硬约束。
4. **自查**：read_skill_resource 读 `resources/defect-checklist.md`，修改后写 `final.md`，set_phase(FINAL)。

## 硬约束

- 封面标题 ≤ 20 字，必须有信息增量；结构模板见 `resources/note-templates.md`。
- 正文 300-800 字；第一行直接给结论或利益点，不铺垫。
- 分点用 emoji 做视觉锚点，每点 ≤ 2 行；全文 emoji ≤ 10 个。
- 语气像朋友分享，第一人称真实视角；不编造"亲测"经历——用户没提供的体验细节不虚构。
- 结尾 3-6 个标签：1 个大词 + 2 个精准词 + 1 个场景词。
- 不写绝对功效（"7天必瘦"），不贬一捧一。

## 细节指针

- 结构与封面模板：`resources/note-templates.md`
- 交稿前自查：`resources/defect-checklist.md`