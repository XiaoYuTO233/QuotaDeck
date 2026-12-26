package io.github.xiaoyuto233.quotadeck.engine.js

data class StarterScriptTemplate(
    val key: String,
    val name: String,
    val description: String,
    val defaultBaseUrl: String,
    val scriptContent: String,
)

/**
 * Built-in CC Switch-compatible starter scripts for common LLM relay / API platforms.
 */
object StarterScriptTemplates {

    val all: List<StarterScriptTemplate> = listOf(
        StarterScriptTemplate(
            key = "newapi_oneapi",
            name = "NewAPI / OneAPI Billing",
            description = "Query OpenAI-compatible relay balance via /v1/dashboard/billing/subscription",
            defaultBaseUrl = "https://your-relay.example.com",
            scriptContent = """
                ({
                  request: {
                    url: "{{baseUrl}}/v1/dashboard/billing/subscription",
                    method: "GET",
                    headers: {
                      "Authorization": "Bearer {{apiKey}}",
                      "Accept": "application/json"
                    }
                  },
                  extractor: function(response) {
                    if (!response || typeof response.hard_limit_usd !== "number") {
                      return {
                        isValid: false,
                        invalidMessage: response && response.error ? String(response.error.message || response.error) : "Missing hard_limit_usd"
                      };
                    }
                    return {
                      isValid: true,
                      planName: response.plan ? (response.plan.title || "API Quota") : "API Quota",
                      remaining: response.hard_limit_usd,
                      total: response.system_hard_limit_usd || response.hard_limit_usd,
                      unit: "USD",
                      extra: response.access_until ? ("Expires: " + new Date(response.access_until * 1000).toISOString().slice(0, 10)) : null
                    };
                  }
                })
            """.trimIndent(),
        ),
        StarterScriptTemplate(
            key = "deepseek_ccswitch",
            name = "DeepSeek Balance (CC Switch)",
            description = "CC Switch-compatible DeepSeek /user/balance script",
            defaultBaseUrl = "https://api.deepseek.com",
            scriptContent = """
                ({
                  request: {
                    url: "{{baseUrl}}/user/balance",
                    method: "GET",
                    headers: {
                      "Authorization": "Bearer {{apiKey}}",
                      "Accept": "application/json"
                    }
                  },
                  extractor: function(response) {
                    if (!response || !Array.isArray(response.balance_infos)) {
                      return { isValid: false, invalidMessage: "Invalid DeepSeek response" };
                    }
                    return response.balance_infos.map(function(info) {
                      return {
                        isValid: response.is_available !== false,
                        planName: "DeepSeek (" + (info.currency || "CNY") + ")",
                        remaining: parseFloat(info.total_balance || "0"),
                        unit: info.currency || "CNY",
                        extra: "Granted: " + (info.granted_balance || "0") + " · Topped-up: " + (info.topped_up_balance || "0")
                      };
                    });
                  }
                })
            """.trimIndent(),
        ),
        StarterScriptTemplate(
            key = "window_quota_demo",
            name = "Generic Window & Balance",
            description = "Template showing both balance and rolling window progress with reset countdown",
            defaultBaseUrl = "https://api.example.com",
            scriptContent = """
                ({
                  request: {
                    url: "{{baseUrl}}/v1/quota",
                    method: "GET",
                    headers: {
                      "Authorization": "Bearer {{accessToken}}",
                      "X-User-Id": "{{userId}}"
                    }
                  },
                  extractor: function(response) {
                    if (!response) {
                      return { isValid: false, invalidMessage: "Empty response" };
                    }
                    return [
                      {
                        isValid: true,
                        planName: response.plan || "Balance",
                        remaining: Number(response.balance || 0),
                        unit: response.currency || "USD"
                      },
                      {
                        isValid: true,
                        planName: "Rolling Window",
                        used: Number(response.window_used || 0),
                        total: Number(response.window_total || 100),
                        unit: "%",
                        resetAt: response.reset_at || null
                      }
                    ];
                  }
                })
            """.trimIndent(),
        ),
    )
}
