package com.fr.plugin.frmcp;

import com.fr.web.struct.Component;
import com.fr.web.struct.Filter;
import com.fr.web.struct.browser.RequestClient;
import com.fr.web.struct.category.ScriptPath;

/**
 * 「API 密钥」管理区的客户端脚本资源声明（随平台静态资源通道下发）。
 */
public class McpKeysPanelComponent extends Component {

    public static final McpKeysPanelComponent KEY = new McpKeysPanelComponent();

    private McpKeysPanelComponent() {
    }

    @Override
    public ScriptPath script(RequestClient requestClient) {
        return ScriptPath.build("com/fr/plugin/frmcp/web/frmcp-keys-panel.js");
    }

    @Override
    public Filter filter() {
        return () -> true;
    }
}
