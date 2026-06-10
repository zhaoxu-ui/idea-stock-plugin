# Stock Quote Viewer

一个用于 IntelliJ IDEA 的股票行情插件，可以在 IDE 右侧工具窗口里管理自选股、查看实时行情、分时图、K 线、集合竞价、成交明细和技术信号。

作者：魏少杰

## 功能

- 自选股管理：支持搜索、添加、删除和手动刷新。
- 实时行情：展示价格、涨跌额、涨跌幅、成交量、成交额等基础行情。
- 分时图：展示分时价格曲线、成交量、MACD，并以昨收价作为涨跌幅 0 轴。
- K 线图：支持日 K、周 K、月 K，包含成交量和 MACD。
- 集合竞价：展示早盘和收盘集合竞价明细。
- 成交明细：展示最新逐笔成交数据。
- 技术信号：基于 K 线、分时价格、MACD、成交量、内外盘等指标给出观察提示。
- 资讯：展示个股资讯、热点新闻和财经快讯，兼容同花顺、新浪财经、雪球等来源。
- 智能盯盘：新增 `智能` 标签页，提供异动雷达、机会评分卡、每日复盘和高优先级 IDEA 通知。
- 云端 AI 解读：可选接入 OpenAI-compatible 模型，通过站点、Key 和模型名生成实时辅助解读。
- 自动刷新：仅在 A 股交易相关时段自动刷新，午休和非交易时段停止自动刷新。
- 数据和网络设置：支持真实行情、Mock 数据、请求超时、代理、红涨绿跌配色等配置。

## 自动刷新规则

自动刷新只在工作日以下时间段生效：

- `09:14-11:30`
- `13:00-15:10`

其他时间不会自动刷新，需要点击工具窗口里的 `刷新` 按钮手动更新。

## 安装

1. 在 IDEA 中打开 `Settings/Preferences -> Plugins`。
2. 点击齿轮按钮，选择 `Install Plugin from Disk...`。
3. 选择构建生成的插件包：

```text
build/distributions/idea-stock-plugin-1.0.0.zip
```

4. 安装完成后重启 IDEA。
5. 打开右侧工具窗口 `Stock Quotes`。

## 使用

### 添加股票

在顶部搜索框输入股票代码、名称或拼音，选择搜索结果后点击 `添加`，也可以直接回车添加。

支持示例：

- A 股代码：`600004`、`000001`
- 指数别名：`大盘`、`上证指数`、`创业板`、`深成指`
- 东财 secid：`1.000001`、`0.399006`
- 板块代码：`BK1663` 或 `90.BK1663`

### 删除股票

先在上方自选股列表中单击选中一行，再点击 `删除`。插件会弹出确认框，确认后移除该股票并清空下方详情和图表。

### 查看图表

单击自选股列表中的股票后，下方图表区域会加载：

- `分时`
- `日K`
- `周K`
- `月K`
- `技术信号`
- `集合竞价`
- `成交明细`

分时图鼠标悬停时会展示时间、价格、涨跌幅和成交量。

### 智能盯盘

下方 `智能` 标签页会基于当前自选股生成：

- 异动雷达：展示涨跌幅、分时放量、价格突破、技术信号、竞价异动和资讯关键词。
- 机会评分卡：按趋势、量能、资讯、风险和综合关注度给每只股票打分，并展示可解释原因。
- 每日复盘：汇总重点关注、风险抬头、放量活跃、资讯驱动和雷达事件数量。
- 高优先级通知：仅对高等级异动触发 IDEA 气泡通知，并按股票和事件类型做短时间去重。

智能盯盘只在打开 `智能` 标签页、手动刷新或设置变更时执行较重的数据分析，避免普通自动刷新放大网络负载。

启用云端 AI 后，`AI 解读` 区块会在本地雷达、评分卡和复盘先渲染完成后再异步生成。插件只发送精简后的规则分析、重点标的、事件、评分和新闻标题，不发送完整分时、逐笔成交或 K 线数组。AI 解读失败或超时不会影响本地盯盘结果。

## 设置

进入 `Settings/Preferences -> Tools -> Stock Quote Settings` 可以配置：

- 是否启用自动刷新
- 红涨绿跌配色
- 是否使用 Mock 数据
- 请求超时时间
- 代理地址和端口
- 是否启用云端 AI 解读
- AI 站点、AI Key 和 AI 模型名

自动刷新间隔默认 5 秒、最少 1 秒，但只在交易相关时段生效。

默认单接口请求超时为 4 秒。某个行情或资讯源失败、超时或返回空数据时，插件会继续尝试后续兼容源。

AI 站点使用 OpenAI-compatible Chat Completions 接口，填写基础地址即可，例如 `https://api.example.com` 或 `https://api.example.com/v1`。插件会请求 `/v1/chat/completions`，也可以通过 `刷新模型` 从 `/v1/models` 拉取可选模型；模型框仍支持手动输入。远程站点必须使用 HTTPS，本机 `localhost`/`127.0.0.1` 模型服务可使用 HTTP。AI Key 会优先写入 IntelliJ PasswordSafe；如果当前环境无法写入 PasswordSafe，Key 只保存在本次会话内，不写入 `stock-settings.xml`。AI 请求会复用上方代理地址和端口。

## 构建

项目使用 Kotlin 和 IntelliJ Platform Gradle Plugin 构建，依赖本机 IntelliJ IDEA。默认路径为 `/Applications/IntelliJ IDEA.app`，也可以通过 `ideaLocalPath` 或 `IDEA_LOCAL_PATH` 覆盖：

```bash
JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home" ./gradlew test buildPlugin -PideaLocalPath="/Applications/IntelliJ IDEA.app" --no-daemon
```

推荐使用 IDEA 自带 JBR 运行构建：

```bash
JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home" ./gradlew test buildPlugin --no-daemon
```

如果 JetBrains 仓库网络不稳定，但依赖已经有本地缓存，可以使用离线构建：

```bash
JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home" ./gradlew test buildPlugin --offline --no-daemon
```

构建产物位于：

```text
build/distributions/idea-stock-plugin-1.0.0.zip
```

## 测试

运行全部测试：

```bash
JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home" ./gradlew test --no-daemon
```

测试覆盖重点包括：

- 东财行情解析
- 指数和板块 QuoteID 处理
- 分时集合竞价点过滤
- MACD 和技术信号计算
- 自动刷新交易时段判断
- 搜索框焦点和实时刷新策略

## 注意

- 技术信号仅基于公开行情和技术指标做观察提示，不构成投资建议。
- 智能盯盘的雷达、评分和复盘均为本地规则生成的观察信息，不构成投资建议。
- 云端 AI 解读仅基于插件提供的精简上下文做辅助总结，不构成投资建议。
- 分时主图会过滤 `09:30` 前的集合竞价点，避免异常竞价价格压缩连续竞价价格轴。
- 图表使用 JCEF 渲染，如果当前 IDE 环境不支持 JCEF，图表区域会显示不可用提示。
