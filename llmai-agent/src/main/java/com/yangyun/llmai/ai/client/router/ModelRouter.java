package com.yangyun.llmai.ai.client.router;

import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.config.AgentConfig;
import com.yangyun.llmai.ai.config.AgentConfigProperties;

import java.util.List;



public interface ModelRouter {
    ResolvedConfig select(String agentKey);
    ResolvedConfig nextFallback(ResolvedConfig current, Exception e);
}

