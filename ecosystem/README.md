# ecosystem · 跨项目层（L0）

存放被两个以上项目共用的内容，全工作区唯一副本。

## 目录

- `docs/` 跨项目规范：设计令牌、身份契约、子域规划、项目清单约定、决策记录（ADR）
- `reports/` 规划报告（HTML）与配套资源（assets、_shared）

## 规则

- 删掉任何一个项目后仍然成立的内容才放在这里；否则放回对应项目的 `docs/<project>/`
- 新增跨项目决策一律新增 ADR 文件（`docs/decisions/NNNN-短标题.md`），只增不改
- HTML 报告之间通过相对路径共享 `assets/` 与 `_shared/`，两者必须与报告同级

> 结构与规则的完整说明见 `reports/workspace-docs-and-blog-design.html`
