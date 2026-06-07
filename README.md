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
- 自动刷新：仅在 A 股交易相关时段自动刷新，午休和非交易时段停止自动刷新。
- 数据源设置：支持真实行情、Mock 数据、请求超时、代理、红涨绿跌配色等配置。

## 自动刷新规则

自动刷新只在工作日以下时间段生效：

- `09:14-11:30`
- `13:00-15:10`

其他时间不会自动每秒刷新，需要点击工具窗口里的 `刷新` 按钮手动更新。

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

## 设置

进入 `Settings/Preferences -> Tools -> Stock Quote Settings` 可以配置：

- 默认市场
- 是否启用自动刷新
- 红涨绿跌配色
- 是否使用 Mock 数据
- 数据源 URL
- 请求超时时间
- 代理地址和端口

当前自动刷新间隔固定为 1 秒，但只在交易相关时段生效。

默认单接口请求超时为 4 秒。某个行情或资讯源失败、超时或返回空数据时，插件会继续尝试后续兼容源。

## 构建

项目使用 Kotlin 和 IntelliJ Platform Gradle Plugin 构建，依赖本机 IntelliJ IDEA：

```kotlin
intellijPlatform {
    local("/Applications/IntelliJ IDEA.app")
}
```

推荐使用 IDEA 自带 JBR 运行构建：

```bash
JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home" ./gradlew test buildPlugin --no-daemon
```

如果本机 Gradle Wrapper 不可用，可以使用 Gradle 9.0.0：

```bash
JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home" gradle test buildPlugin --no-daemon
```

如果 JetBrains 仓库网络不稳定，但依赖已经有本地缓存，可以使用离线构建：

```bash
JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home" gradle test buildPlugin --offline --no-daemon
```

构建产物位于：

```text
build/distributions/idea-stock-plugin-1.0.0.zip
```

## 测试

运行全部测试：

```bash
JAVA_HOME="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home" gradle test --no-daemon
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
- 分时主图会过滤 `09:30` 前的集合竞价点，避免异常竞价价格压缩连续竞价价格轴。
- 图表使用 JCEF 渲染，如果当前 IDE 环境不支持 JCEF，图表区域会显示不可用提示。
