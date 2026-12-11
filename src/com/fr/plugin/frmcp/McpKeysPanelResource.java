package com.fr.plugin.frmcp;

import com.fr.decision.fun.impl.AbstractComposeWebResourceProvider;
import com.fr.decision.web.MainComponent;
import com.fr.stable.fun.mark.WebCoalition;
import com.fr.web.struct.Atom;

/**
 * 把「API 密钥」自助管理前端脚本挂进平台主组件，随决策平台 SPA 加载；
 * 脚本在「账号设置」弹层出现后注入 API 密钥管理区。
 */
public class McpKeysPanelResource extends AbstractComposeWebResourceProvider {

    @Override
    public WebCoalition[] webCoalitions() {
        return new WebCoalition[]{new KeysPanelCoalition()};
    }

    private static class KeysPanelCoalition implements WebCoalition {

        @Override
        public int currentAPILevel() {
            return 1;
        }

        @Override
        public String mark4Provider() {
            return getClass().getName();
        }

        @Override
        public Atom attach() {
            return MainComponent.KEY;
        }

        @Override
        public Atom client() {
            return McpKeysPanelComponent.KEY;
        }

        @Override
        public Atom[] clients() {
            return new Atom[]{client()};
        }
    }
}
