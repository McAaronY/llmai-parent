package com.yangyun.llmai.ai.client.router;

import com.yangyun.llmai.ai.client.model.ResolvedConfig;



public interface ModelRouter {
    ResolvedConfig select(String agentKey);

    ResolvedConfig nextFallback(ResolvedConfig current, Exception e);
}

