/**
 * 「API 密钥（MCP）」自助管理区——注入平台账号设置弹层。
 * 账号设置是同文档内的弹层（每次打开重建、关闭销毁）：轮询等 .dec-user-account-setting
 * 出现即注入，以「内容区是否已带 data-frmcp-keys 标记」判幂等。
 * 数据端点：GET/POST {Dec.fineServletURL}/frmcp/keys、POST .../frmcp/keys/delete；
 * 原生 fetch + Bearer token 头 + credentials include。
 * 明文 key 仅创建响应返回一次；删除走 confirm。
 */
(function () {
    var SECTION_MARK = "data-frmcp-keys";
    var COLOR_NORMAL = "#091E40";
    var COLOR_MUTED = "rgba(9,30,64,0.5)";
    var COLOR_ERROR = "rgb(230,82,81)";
    var BTN_STYLE = "flex:none; margin-left:10px; height:24px; padding:0 10px; border:1px solid #3685F2;" +
        " border-radius:3px; background:#fff; color:#3685F2; font-size:12px; cursor:pointer; line-height:22px;";
    var BTN_SMALL_STYLE = "flex:none; margin-left:8px; height:20px; padding:0 8px; border:1px solid #d0d0d0;" +
        " border-radius:3px; background:#fff; color:#666; font-size:12px; cursor:pointer; line-height:18px;";

    function token() {
        try {
            return BI.Cache.getCookie(DecCst.Cookie.TOKEN) || "";
        } catch (e) {
            return "";
        }
    }

    function api(path, opts, done) {
        opts = opts || {};
        fetch(Dec.fineServletURL + "/frmcp/keys" + (path || ""), {
            method: opts.method || "GET",
            credentials: "include",
            headers: {
                Authorization: "Bearer " + token(),
                "Content-Type": "application/json"
            },
            body: opts.body ? JSON.stringify(opts.body) : undefined
        }).then(function (res) {
            return res.json();
        }).then(function (json) {
            var data = (json && json.data) || {};
            done(data);
        }).catch(function () {
            done({ok: false, message: "请求失败，请重试"});
        });
    }

    function el(tag, style, text) {
        var node = document.createElement(tag);
        if (style) {
            node.style.cssText = style;
        }
        if (text !== undefined) {
            node.textContent = text;
        }
        return node;
    }

    function makeButton(text, style, onClick) {
        var btn = el("button", style, text);
        btn.type = "button";
        btn.addEventListener("click", onClick);
        btn.addEventListener("mouseenter", function () {
            btn.style.background = "#3685F2";
            btn.style.color = "#fff";
            btn.style.borderColor = "#3685F2";
        });
        btn.addEventListener("mouseleave", function () {
            btn.style.background = "#fff";
            btn.style.color = style.indexOf("solid #d0d0d0") >= 0 ? "#666" : "#3685F2";
            btn.style.borderColor = style.indexOf("solid #d0d0d0") >= 0 ? "#d0d0d0" : "#3685F2";
        });
        return btn;
    }

    function fmtTime(ms) {
        if (!ms) {
            return "—";
        }
        var d = new Date(ms);
        function p(n) {
            return n < 10 ? "0" + n : "" + n;
        }
        return d.getFullYear() + "-" + p(d.getMonth() + 1) + "-" + p(d.getDate()) +
            " " + p(d.getHours()) + ":" + p(d.getMinutes());
    }

    function copyText(text, done) {
        if (navigator.clipboard && navigator.clipboard.writeText && window.isSecureContext) {
            navigator.clipboard.writeText(text).then(function () {
                done && done(true);
            }, function () {
                fallback();
            });
        } else {
            fallback();
        }

        function fallback() {
            try {
                var ta = document.createElement("textarea");
                ta.value = text;
                ta.style.position = "fixed";
                ta.style.opacity = "0";
                document.body.appendChild(ta);
                ta.select();
                var ok = document.execCommand("copy");
                document.body.removeChild(ta);
                done && done(ok);
            } catch (e) {
                done && done(false);
            }
        }
    }

    /**
     * 向弹层行容器注入管理区。返回注入的 section（null=锚点未就绪）。
     * section 内部自管状态（刷新/展开收起/生成流）。
     */
    function buildSection() {
        var section = el("div", "position:relative; margin-top:8px;");
        section.setAttribute(SECTION_MARK, "1");

        // 头行：label「API 密钥」+ 副标题（MCP 外部客户端凭据）+ 管理按钮（展开/收起）
        var headRow = el("div", "display:flex; align-items:center; height:28px;");
        var label = el("div", "font-weight:700; font-size:12px; color:" + COLOR_NORMAL + "; line-height:28px;", "API 密钥");
        var sub = el("div", "font-size:12px; color:" + COLOR_MUTED + "; margin-left:8px; overflow:hidden;" +
            " white-space:nowrap; text-overflow:ellipsis; flex:1 1 auto;", "供 MCP 客户端接入报表数据服务");
        var manageBtn = makeButton("管理", BTN_STYLE, function () {
            expanded = !expanded;
            manageBtn.textContent = expanded ? "收起" : "管理";
            bodyBox.style.display = expanded ? "" : "none";
            if (expanded) {
                refreshList();
            }
        });
        headRow.appendChild(label);
        headRow.appendChild(sub);
        headRow.appendChild(manageBtn);
        section.appendChild(headRow);

        // 展开区：提示行 / 生成流 / 列表 / 一次性 key 展示
        var bodyBox = el("div", "display:none; padding-left:0;");
        var expanded = false;
        section.appendChild(bodyBox);

        var msgEl = null; // 错误/反馈信息行
        function showMsg(text, isError) {
            if (!msgEl) {
                return;
            }
            msgEl.textContent = text || "";
            msgEl.style.color = isError ? COLOR_ERROR : COLOR_MUTED;
            msgEl.style.display = text ? "" : "none";
        }

        function refreshList() {
            api("", null, function (data) {
                renderList(data);
            });
        }

        // 列表区（含生成新密钥按钮行）
        var listBox = el("div", "max-height:128px; overflow-y:auto; border:1px solid #e8e8e8;" +
            " border-radius:3px; background:#fafafa;");
        bodyBox.appendChild(listBox);

        msgEl = el("div", "display:none; font-size:12px; line-height:18px; margin-top:4px;");
        bodyBox.appendChild(msgEl);

        // 一次性 key 展示区（创建成功后替换列表短暂展示，关闭后回列表）
        function showRawKey(data) {
            listBox.innerHTML = "";
            listBox.style.maxHeight = "160px";
            var tip = el("div", "padding:6px 8px 2px; font-size:12px; color:#E65251; font-weight:700;",
                "密钥仅完整显示一次，请立即复制保存：");
            listBox.appendChild(tip);
            var ta = document.createElement("textarea");
            ta.readOnly = true;
            ta.value = data.key || "";
            ta.style.cssText = "width:calc(100% - 16px); margin:2px 8px; height:44px; resize:none;" +
                " border:1px solid #d0d0d0; border-radius:3px; padding:4px 6px; font-size:12px;" +
                " font-family:Menlo,Consolas,monospace; color:" + COLOR_NORMAL + "; box-sizing:border-box;";
            listBox.appendChild(ta);
            var actions = el("div", "display:flex; align-items:center; padding:2px 8px 8px;");
            actions.appendChild(makeButton("复制", BTN_STYLE, function () {
                copyText(data.key || "", function (ok) {
                    showMsg(ok ? "已复制到剪贴板" : "复制失败，请手动选择复制", !ok);
                });
            }));
            actions.appendChild(makeButton("已保存，返回列表", BTN_STYLE, function () {
                listBox.style.maxHeight = "128px";
                refreshList();
            }));
            listBox.appendChild(actions);
        }

        // 列表 + 「生成新密钥」按钮行 + 内联命名流
        function renderList(data) {
            listBox.innerHTML = "";
            listBox.style.maxHeight = "128px";
            var keys = (data && data.keys) || [];
            if (!data || data.ok === false) {
                listBox.appendChild(el("div", "padding:8px; font-size:12px; color:" + COLOR_ERROR + ";",
                    data.message || "加载失败"));
                return;
            }
            if (!keys.length) {
                listBox.appendChild(el("div", "padding:8px; font-size:12px; color:" + COLOR_MUTED + ";",
                    "还没有密钥。点击「生成新密钥」创建一把。"));
                return;
            }
            keys.forEach(function (k) {
                var row = el("div", "display:flex; align-items:center; padding:3px 8px;" +
                    " border-bottom:1px solid #eee; font-size:12px; color:" + COLOR_NORMAL + ";");
                var name = el("div", "flex:none; max-width:34%; overflow:hidden; white-space:nowrap;" +
                    " text-overflow:ellipsis; font-weight:700;", k.name || "API Key");
                name.title = k.name || "";
                var meta = el("div", "flex:1 1 auto; min-width:0; margin-left:8px; overflow:hidden;" +
                    " white-space:nowrap; text-overflow:ellipsis; color:" + COLOR_MUTED + ";",
                    fmtTime(k.created) + " 创建 · " + String(k.hash || "").slice(0, 8) +
                    " · 最后使用 " + fmtTime(k.lastUsed));
                meta.title = (k.hash || "").slice(0, 16);
                row.appendChild(name);
                row.appendChild(meta);
                row.appendChild(makeButton("删除", BTN_SMALL_STYLE, function () {
                    if (!window.confirm("确定删除密钥「" + (k.name || "API Key") + "」？删除后立即失效。")) {
                        return;
                    }
                    api("/delete", {method: "POST", body: {hash: k.hash}}, function (res) {
                        if (res && res.ok) {
                            showMsg("已删除", false);
                            refreshList();
                        } else {
                            showMsg((res && res.message) || "删除失败", true);
                        }
                    });
                }));
                listBox.appendChild(row);
            });
        }

        // 底行：生成新密钥 + 内联命名输入流
        var createRow = el("div", "display:flex; align-items:center; margin-top:6px; min-height:24px;");
        var nameInput = null;
        function showCreateFlow() {
            createRow.innerHTML = "";
            nameInput = el("input");
            nameInput.type = "text";
            nameInput.placeholder = "密钥名称（可选，便于识别用途）";
            nameInput.style.cssText = "flex:1 1 auto; min-width:0; height:24px; border:none;" +
                " border-bottom:1px solid #d0d0d0; outline:none; padding:0 6px; font-size:12px;" +
                " color:" + COLOR_NORMAL + "; background:transparent; box-sizing:border-box;";
            nameInput.addEventListener("focus", function () {
                nameInput.style.borderBottomColor = "#3685F2";
            });
            nameInput.addEventListener("blur", function () {
                nameInput.style.borderBottomColor = "#d0d0d0";
            });
            createRow.appendChild(nameInput);
            createRow.appendChild(makeButton("生成", BTN_STYLE, function () {
                api("", {method: "POST", body: {name: nameInput.value || ""}}, function (data) {
                    if (data && data.ok) {
                        showCreateEntry();
                        showRawKey(data);
                    } else {
                        showMsg((data && data.message) || "生成失败", true);
                    }
                });
            }));
            createRow.appendChild(makeButton("取消", BTN_SMALL_STYLE, function () {
                showCreateEntry();
            }));
            nameInput.focus();
        }

        function showCreateEntry() {
            createRow.innerHTML = "";
            createRow.appendChild(makeButton("生成新密钥", BTN_STYLE, function () {
                showMsg("", false);
                showCreateFlow();
            }));
        }
        showCreateEntry();
        bodyBox.appendChild(createRow);

        return section;
    }

    /** 定位当前打开的 账号设置 弹层行容器（.dec-user-account-setting 下第一个 .bi-v） */
    function findRowsContainer() {
        var roots = document.querySelectorAll(".dec-user-account-setting");
        for (var i = 0; i < roots.length; i++) {
            var root = roots[i];
            // 只认可见弹层（offsetParent 链非零）
            if (root.offsetWidth > 0 && root.offsetHeight > 0) {
                var rows = root.querySelector(".bi-v");
                if (rows) {
                    return rows;
                }
            }
        }
        return null;
    }

    function inject() {
        var rows = findRowsContainer();
        if (!rows) {
            return;
        }
        // 幂等：弹层每次打开是新 DOM，按标记判（标记随弹层销毁一起消失）
        if (rows.querySelector("[" + SECTION_MARK + "]")) {
            return;
        }
        try {
            rows.appendChild(buildSection());
        } catch (e) {
            // 单轮异常忽略，下轮重试
        }
    }

    // 账号设置弹层动态创建销毁：轮询永不停止（设上限轮数会让
    // 重开弹层后不再注入）。inject 幂等，开销可忽略
    (function waitInject() {
        try {
            inject();
        } catch (e) {
            // 忽略
        }
        setTimeout(waitInject, 800);
    })();
})();
