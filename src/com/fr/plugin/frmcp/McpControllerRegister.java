package com.fr.plugin.frmcp;

import com.fr.decision.fun.impl.AbstractControllerRegisterProvider;

/**
 * 注册 MCP 控制器：McpRpcController（JSON-RPC decision 通道）+ McpKeyController（API key 自助管理）。
 */
public class McpControllerRegister extends AbstractControllerRegisterProvider {

    @Override
    public Class<?>[] getControllers() {
        return new Class<?>[]{McpRpcController.class, McpKeyController.class};
    }
}
