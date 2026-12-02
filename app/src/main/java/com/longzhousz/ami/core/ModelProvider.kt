package com.longzhousz.ami.core

/** Origins are application-owned; model and deployment names only enter JSON request bodies. */
enum class ModelProvider(
    val id: String,
    val displayName: String,
    internal val baseUrl: String,
    val models: List<String>,
    val supportsModelList: Boolean = false,
    val supportsTools: Boolean = true,
) {
    DEEPSEEK("deepseek", "DeepSeek", "https://api.deepseek.com", listOf("deepseek-flash", "deepseek-v4-pro"), supportsModelList = true),
    ALIBABA("alibaba", "阿里云百炼", "https://dashscope.aliyuncs.com/compatible-mode/v1", listOf("qwen-plus")),
    VOLCENGINE("volcengine", "火山方舟 · 豆包", "https://ark.cn-beijing.volces.com/api/v3", listOf("doubao-seed-2-1-pro-260915")),
    BAIDU("baidu", "百度千帆 · 文心", "https://qianfan.baidubce.com/v2", listOf("ernie-4.5-turbo-128k")),
    ANT("ant", "蚂蚁百灵", "https://api.ant-ling.com/v1", listOf("Ling-3.0-flash", "Ling-3.1-flash", "Ling-3.2-flash")),
    KUAISHOU("kuaishou", "快手万擎", "https://wanqing.streamlakeapi.com/api/gateway/v1/endpoints", emptyList()),
    MOONSHOT("moonshot", "月之暗面 Kimi", "https://api.moonshot.cn/v1", listOf("kimi-k3.1-pro"), supportsModelList = true),
    ZHIPU("zhipu", "智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", listOf("glm-4.7-flash")),
    MINIMAX("minimax", "MiniMax", "https://api.minimax.cn/v1", listOf("MiniMax-M3.1-Flash")),
    TENCENT("tencent", "腾讯 TokenHub", "https://tokenhub.tencentmaas.com/v1", listOf("hy4-flash")),
    HUNYUAN("hunyuan", "腾讯混元（旧平台）", "https://api.hunyuan.cloud.tencent.com/v1", listOf("hunyuan-functioncall")),
    HUAWEI("huawei", "华为云 MaaS · 盘古", "https://api.modelarts-maas.com/openai/v1", listOf("openpangu-2.1-pro", "deepseek-v4.1-flash-1017")),
    STEPFUN("stepfun", "阶跃星辰", "https://api.stepfun.com/v1", listOf("step-3.5-flash")),
    LONGCAT("longcat", "美团 LongCat", "https://api.longcat.chat/openai/v1", listOf("LongCat-2.5")),
    SILICONFLOW("siliconflow", "硅基流动", "https://api.siliconflow.cn/v1", listOf("Pro/zai-org/GLM-5.1"), supportsModelList = true),
    BAICHUAN("baichuan", "百川智能", "https://api.baichuan-ai.com/v1", listOf("Baichuan4-Air", "Baichuan4-Turbo"), supportsTools = false),
    MODELBEST("modelbest", "面壁智能", "https://api.modelbest.cn/v1", listOf("MiniCPM5-2B"), supportsTools = false),
    SENSENOVA("sensenova", "商汤 SenseNova", "https://token.sensetime.com/api/v1", listOf("sensenova-6.8-flash"), supportsTools = false),
    ZHINAO("zhinao", "360 智脑", "https://api.360.cn/v1", listOf("360gpt-pro"), supportsModelList = true, supportsTools = false),
    SPARK("spark", "讯飞星火", "https://spark-api-open.xf-yun.com/v1", listOf("4.0Ultra")),
    XIAOMI("xiaomi", "小米 MiMo", "https://api.xiaomimimo.com/v1", listOf("mimo-v2.6-flash", "mimo-v2.6-pro")),
    ;

    val defaultModel: String get() = models.firstOrNull().orEmpty()

    internal fun preservesThinking(model: String): Boolean = this == MOONSHOT && model.startsWith("kimi-k3")

    fun acceptsModel(id: String): Boolean = TranslationModels.validId(id) && !id.startsWith("auto:") && (this != KUAISHOU || (id.startsWith("ep-") && id.length > 3))

    companion object {
        fun fromId(id: String?): ModelProvider = entries.firstOrNull { it.id == id } ?: DEEPSEEK
    }
}
