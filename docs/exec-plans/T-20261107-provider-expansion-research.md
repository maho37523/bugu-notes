# 扩展厂商候选与模型控件核对

2026-11-07；状态：完成（公开官方文档范围；部分来源受阻）；负责人：本聊天 Codex，只读资料调查。关联 [实施任务](T-20261107-creation-workspace.md)。起点 `56e10de`，沿用Compose/手写HTTP/SSE；用户已确认本轮仅给候选，不新增厂商或进行真实账号/API测试。

## 候选与分批建议（建议，不是确认支持）

| 厂商 | 官方核对事实 | 接入/模型发现及思考差异 | 建议 |
| --- | --- | --- | --- |
| Kimi / Moonshot | [快速开始](https://platform.kimi.ai/docs/get-your-api-key) 明确API Key及Chat Completions/Responses/Messages三种接口；[模型表](https://platform.kimi.ai/docs/models) 给出当前可用和退役项 | [思考文档](https://platform.kimi.ai/docs/guide/use-thinking-models)：K3/K3.1 Pro使用low/high/max且不可关闭；部分旧模型有不同开关，保留历史reasoning有独立要求。账号实际目录接口和中国区域地址仍需专项核实 | 第一批候选，单独provider保留模型和协议规则；先补历史reasoning留存能力，不能直接套通用自定义 |
| 智谱 / Z.AI | [Chat Completion](https://docs.z.ai/api-reference/llm/chat-completion) 声明Bearer及独立API地址 | GLM5.3系列不可关闭思考，low/high/max；旧模型及兼容别名映射不同；中国站/国际站与Coding Plan分开。账号目录接口本轮未确认 | 第一批候选，先选具体区域/产品路径，再逐模型定义 |
| MiniMax | [Anthropic兼容接口](https://platform.minimax.io/docs/api-reference/text-anthropic-api) 提供Bearer与Messages接入及当前模型表 | M3.1-Flash支持五档effort而不能关闭；M3的思考开关行为不同；部分采样参数接受但无效，不能展示为真实控制；模型发现接口未确认 | 第一批候选，复用Messages编码并保留独立规则；不复用Claude模型能力 |
| Mistral | [Models API](https://docs.mistral.ai/api/endpoint/models) 提供Bearer与模型列表/单模型读取 | 模型目录可读取；具体思考模型、推理协议和控制范围本轮未完整核实 | 第二批候选，补逐模型能力文档后决定 |
| Gemini | 官方 [Thinking](https://ai.google.dev/gemini-api/docs/thinking)、[Models](https://ai.google.dev/api/models) 读取失败（工具不支持返回的text/markdown类型） | 不能以搜索摘要确认认证、枚举强度/token预算、账号能力或模型发现细节 | 第二批研究候选；需可读取的一手页面后再写规则，本轮不承诺支持 |
| 豆包 / 火山方舟 | 官方 [深度思考](https://docs.volcengine.com/docs/ark/responses-api-deep-thinking?lang=en) / [模型参数](https://docs.volcengine.com/docs/ark/model-parameter-support?lang=en) 本轮多次超时；另一个数字文档链接已重定向至智能体API，不适合套用 | 不能将Managed Agents参数、推理接入点和底层模型直接混用；认证、模型发现、实际档位仍待完整核查 | 第二批研究候选，优先恢复官方资料可读性 |

第一批也需要用户选择具体厂商、区域和批次；本报告不意味着已接入。国内/国际套餐和编程订阅不当作同一个账号能力，不按“OpenAI兼容”抹去差异。与沿用现有四家API相比，前三家可复用部分HTTP/SSE，但各有历史reasoning、认证域名/区域和思考字段风险；Gemini可能需要独立协议实现，成本较高（工程推断）。

## 本项目现有模型路径的核对

- [DeepSeek thinking](https://api-docs.deepseek.com/guides/thinking_mode/) 与 [模型目录](https://api-docs.deepseek.com/api/list-models/)：只呈现实际有效档位；目录的effort.supported_levels可驱动规则，兼容别名归并。关闭时不发送伪造强度。
- [Claude effort](https://platform.claude.com/docs/en/build-with-claude/effort)、[thinking](https://platform.claude.com/docs/en/build-with-claude/thinking)、[legacy预算](https://platform.claude.com/docs/en/build-with-claude/extended-thinking)、[目录](https://platform.claude.com/docs/en/api/models/list)：能力目录可分页；具体模型的开关/预算不能从通用示例外推。5.5系列不接受legacy预算；Sonnet5.5最低前置思考模式是between_tools，Haiku5.5使用disabled，Opus5.5不能关闭。预算控件仅用于已核查的4.5/4.6准确ID（4.6预算已弃用但仍可用），>=1024且小于本应用4096总输出限制，非全部服务端可设上限。
- [Qwen兼容API](https://help.aliyun.com/en/model-studio/qwen-api-via-openai-chat-completions)：核对的Qwen3.8模型有效档位为low/medium/xhigh，其他兼容值不能伪装额外档位。当前候选不增加未核实型号的预算/速度控制。
- [OpenAI reasoning](https://developers.openai.com/api/docs/guides/reasoning) 及 [订阅模型与推理](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference)：订阅必须按所选账号目录与Responses路径；API Key的Chat Completions规则不直接套订阅。未声明目录强度时使用模型默认。当前API路径仍Chat Completions；不因文档推荐Responses而擅自切换协议。没有确认当前账号支持的速度选项就不展示。

## 证据、风险与交接

上述链接均于2026-11-07实际请求读取，受阻项已明列。官方声明、工程推断和实际离线回归分开；本报告没有真实认证/模型发现请求或推理证据，价格/配额不做承诺。候选上线前需核实账号/区域、分页、速率限制、准确模型ID、流式终态、reasoning保留及图片边界；线上测试须另获授权，不读取密钥。后续先由用户选择第一批具体厂商，再为每家保存能力目录/文档日期和合成协议fixture。本研究停止写入后不启动新厂商实施。
