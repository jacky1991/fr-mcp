package com.fr.plugin.frmcp;

import com.fr.plugin.transform.ExecuteFunctionRecord;
import com.fr.plugin.transform.FunctionRecorder;

/**
 * 功能点记录锚点（平台装载校验要求：类带 @FunctionRecorder 且至少一个方法带
 * @ExecuteFunctionRecord，否则插件拒载）。
 */
@FunctionRecorder
public class McpFunctionRecorder {

    @ExecuteFunctionRecord
    public String entry() {
        return "frmcp";
    }
}
