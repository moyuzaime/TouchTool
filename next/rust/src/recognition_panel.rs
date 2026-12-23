// 同一浮窗中的参数草稿在应用前不参与保存。
#[derive(Default)]
struct RecognitionPanel {
    rows: Vec<Value>,
    row: usize,
    values: Value,
    draft: Value,
    edit: bool,
    result: Value,
    error: bool,
    region: Option<(String, String)>,
    actions: Vec<String>,
    models: Value,
    expanded: bool,
    choose: bool,
    testing: bool,
    // 模式、选项对应真实值，不能用按钮位置循环代替单选。
    choices: Vec<(String, String)>,
    last_area: String,
    bench_options: bool,
    image_preview: bool,
    ocr_index: usize,
    raw_scroll: i32,
    raw_limit: i32,
    node_preview: Option<(Vec<Value>, Option<usize>, Box4)>,
}
impl RecognitionPanel {
    fn new(e: &Value) -> Self {
        let mut s = Self {
            rows: e["test"].as_array().cloned().unwrap_or_default(),
            models: e["models"].clone(),
            image_preview: e["kind"] == "PinImage",
            ..Self::default()
        };
        s.choose = s.rows.len() > 1;
        if s.enabled() {
            s.values = s.original()
        }
        s
    }
    fn panel_width(&self) -> i32 {
        if self.choose {
            return 264;
        }
        match text(&self.rows[self.row]["name"]) {
            "OCR 测试" if self.image_preview => 264,
            "OCR 测试" | "颜色测试" => 256,
            "控件测试" | "正则路径测试" => 304,
            _ => 264,
        }
    }
    fn testing(&self) -> bool {
        self.enabled() && (self.choose || self.testing)
    }
    fn enabled(&self) -> bool {
        !self.rows.is_empty()
    }
    fn original(&self) -> Value {
        let mut result = json!({});
        if let Some(fields) = self.rows[self.row]["fields"].as_object() {
            for (k, v) in fields {
                result[k] = v["value"].clone()
            }
        }
        if !result["模型"].is_null()
            && self.models[0].is_string()
            && !self
                .models
                .as_array()
                .is_some_and(|v| v.contains(&result["模型"]))
        {
            result["模型"] = self.models[0].clone()
        }
        result
    }
    // 与 ImageMatchPins.previewOptions 共享显隐规则，隐藏项保留草稿但不写回卡片。
    fn visible_options(v: &Value) -> Vec<&'static str> {
        let mode = text(&v["识别方式"]);
        let mut keys = Vec::new();
        match mode {
            "智能识别" => keys.push("识别偏好"),
            "快速识别" => keys.extend(["加速倍率", "原图复核"]),
            "多尺度识别" => keys.push("模板比例"),
            "边缘识别" => keys.extend(["边缘灵敏度", "颜色复核"]),
            "金字塔识别" => keys.push("层数（0 自动）"),
            "高级组合" => {
                keys.extend(["匹配算法", "搜索策略"]);
                let edge = v["匹配算法"] == "边缘";
                if v["搜索策略"] == "降采样" {
                    keys.push("加速倍率")
                }
                if v["搜索策略"] == "金字塔" {
                    keys.push("层数（0 自动）")
                }
                if edge {
                    keys.extend(["边缘灵敏度", "颜色复核"])
                } else if v["搜索策略"] == "降采样" {
                    keys.push("原图复核")
                }
                keys.push("模板比例")
            }
            _ => {}
        }
        keys
    }
    fn applied(&self) -> Value {
        if self.enabled() {
            let mut values = self.values.clone();
            if self.rows[self.row]["name"] == "找图测试" {
                let visible = Self::visible_options(&values);
                if let Some(map) = values.as_object_mut() {
                    map.retain(|k, _| {
                        matches!(k.as_str(), "查找区域" | "相似度" | "识别方式")
                            || visible.contains(&k.as_str())
                    })
                }
            }
            json!({"row":self.row,"values":values})
        } else {
            Value::Null
        }
    }
    // 对已识别的行重新匹配，不重复调用模型。无效正则沿用原版子串回退。
    fn ocr_hit(&self) -> Option<&Value> {
        self.ocr_matches().get(self.ocr_index).copied()
    }
    fn ocr_matches(&self) -> Vec<&Value> {
        let query = text(&self.values["文本"]).to_lowercase();
        if query.is_empty() {
            return vec![];
        }
        let re = regex::RegexBuilder::new(&query)
            .size_limit(1 << 20)
            .build()
            .ok();
        self.result["hits"]
            .as_array()
            .into_iter()
            .flatten()
            .filter(|row| {
                let value = text(&row["text"]).to_lowercase();
                re.as_ref()
                    .map_or_else(|| value.contains(&query), |re| re.is_match(&value))
            })
            .collect()
    }
    fn set(&mut self, k: &str, v: &str) {
        if self.edit {
            if k == "相似度" {
                self.error = false;
            }
            self.draft[k] = json!(v)
        } else {
            self.values[k] = json!(v);
            self.ocr_index = 0;
            if k == "文本" && self.result.is_object() {
                self.result["clicked"] = json!(false)
            }
            if k != "文本" {
                self.expanded = false;
                self.raw_scroll = 0;
                self.result = Value::Null
            }
        }
    }
    fn active(&self) -> &Value {
        if self.edit {
            &self.draft
        } else {
            &self.values
        }
    }
}
impl Picker {
    fn test_button(&mut self, id: i32) -> Value {
        if let Some((kind, value)) = self.test.region.take() {
            if id == 2 {
                let [l, t, r, b] = self.ordered();
                if l < r && t < b {
                    let name = if kind == "PinColor" {
                        "区域限制"
                    } else {
                        "查找区域"
                    };
                    self.test.set(name, &format!("{}({l},{t},{r},{b})", self.w))
                }
            }
            self.kind = kind;
            self.value = value;
            self.full = false;
            self.reset();
            if id == 2 && self.test.rows[self.test.row]["name"] == "找图测试" {
                return self.test_button(-106);
            }
            return self.draw();
        }
        if matches!(id, -102..=-100 | -113) {
            self.test_scroll = 0;
        }
        let t = &mut self.test;
        match id {
            -505 => {
                let i = n(&t.result["selected"]).max(0) as usize;
                let Some(hit) = t.result["hits"][i].as_array() else {
                    return self.draw();
                };
                if hit.len() < 4 || t.node_preview.is_some() {
                    return self.draw();
                }
                let info = &t.result["nodeDetails"][i];
                let path = self.value.lines().last().unwrap_or_default();
                t.node_preview = Some((std::mem::take(&mut self.nodes), self.selected, self.rect));
                let selected = t.result["nodeIndices"][i].as_u64().map(|v| v as usize);
                let tree = t.result["nodeTree"].as_array();
                if let (Some(index), Some(rows)) = (
                    selected,
                    tree.filter(|rows| selected.is_some_and(|j| j < rows.len())),
                ) {
                    self.nodes.clone_from(rows);
                    self.select_node(index);
                } else {
                    self.nodes
                        .push(json!([hit[0], hit[1], hit[2], hit[3], -1, path, info]));
                    self.select_node(0);
                }
                return self.detail_button(45);
            }
            -504 => {
                return json!({"op":"testEdit","name":if self.kind=="PinNodePathTextString"{"控件路径"}else{"控件身份"},"value":self.value})
            }
            -499..=-400 => {
                let Some((k, value)) = t.choices.get((-id - 400) as usize).cloned() else {
                    return self.draw();
                };
                let next = if k == "模板比例" {
                    let current = text(&t.active()[&k]);
                    t.rows[t.row]["fields"][&k]["options"]
                        .as_array()
                        .into_iter()
                        .flatten()
                        .map(text)
                        .filter(|s| current.lines().any(|v| v == *s) != (*s == value))
                        .collect::<Vec<_>>()
                        .join(
                            "
",
                        )
                } else {
                    value
                };
                t.set(&k, &next)
            }
            -114 => {
                if crate::recognition::area(text(&t.values["查找区域"]), self.w, self.h)
                    .is_some_and(|r| r != [0, 0, self.w, self.h])
                {
                    return self.draw();
                }
                if t.last_area.is_empty() {
                    return self.test_button(-109);
                }
                t.values["查找区域"] = json!(t.last_area);
                return self.test_button(-106);
            }
            -115 => {
                let current = text(&t.values["查找区域"]);
                let area = if crate::recognition::area(current, self.w, self.h)
                    .is_some_and(|r| r != [0, 0, self.w, self.h])
                {
                    current
                } else {
                    &t.last_area
                };
                if !area.is_empty() {
                    return json!({"op":"copy","value":area});
                }
            }
            -116 => return json!({"op":"pasteArea"}),
            -117 => t.bench_options = !t.bench_options,
            -118 => return json!({"op":"benchStop"}),
            -503..=-500 => {
                t.bench_options = false;
                let mut job = self.test_button(-106);
                job["bench"] = json!(true);
                job["runs"] = json!([0, 10, 100, 1000][(-id - 500) as usize]);
                return job;
            }
            -113 => {
                t.testing = !t.testing;
                if t.testing {
                    return self.test_button(-106);
                }
            }
            -100 => {
                t.edit = true;
                t.error = false;
                t.draft = t.values.clone()
            }
            -102 => {
                t.edit = false;
                t.error = false
            }
            -103 => {
                let m = t.draft["识别方式"].clone();
                let area = t.draft["查找区域"].clone();
                t.draft = t.original();
                t.draft["查找区域"] = area;
                t.draft["识别方式"] = m;
                t.error = false
            }
            -104 | -105 => {
                let v = text(&t.draft["相似度"])
                    .parse::<i32>()
                    .ok()
                    .filter(|v| *v >= 0)
                    .unwrap_or_else(|| text(&t.values["相似度"]).parse().unwrap_or(80))
                    .clamp(0, 100);
                t.set(
                    "相似度",
                    &(v + if id == -104 { -1 } else { 1 })
                        .clamp(0, 100)
                        .to_string(),
                )
            }
            -106 | -107 | -101 => {
                if id == -101 {
                    if !text(&t.draft["相似度"])
                        .parse::<u8>()
                        .is_ok_and(|v| v <= 100)
                    {
                        t.error = true;
                        return self.draw();
                    }
                    t.values = t.draft.clone();
                    t.edit = false;
                }
                let row = &t.rows[t.row];
                let area = if self.kind == "PinArea" {
                    &self.value
                } else if self.kind == "PinColor" {
                    text(&t.values["区域限制"])
                } else {
                    text(&t.values["查找区域"])
                };
                let rect = crate::recognition::area(area, self.w, self.h)
                    .unwrap_or([0, 0, self.w, self.h]);
                let anchor = if id == -107 && row["name"] == "OCR 测试" {
                    let Some(hit) = t.ocr_hit() else {
                        return self.draw();
                    };
                    Some(hit)
                } else {
                    None
                };
                return json!({"op":"recognize","ocrAnchor":anchor,"rect":rect,"name":row["name"],"type":row["type"],"kind":self.kind,"params":t.values,"value":self.value,"selected":n(&t.result["selected"]),"touch":id== -107});
            }
            -108 => {
                let key = if self.kind == "PinColor" {
                    "区域限制"
                } else {
                    "查找区域"
                };
                if key == "查找区域"
                    && crate::recognition::area(text(&t.values[key]), self.w, self.h)
                        .is_some_and(|r| r != [0, 0, self.w, self.h])
                {
                    t.last_area = text(&t.values[key]).into();
                }
                t.set(key, &format!("{}(0,0,{},{})", self.w, self.w, self.h));
                if t.rows[t.row]["name"] == "找图测试" {
                    return self.test_button(-106);
                }
            }
            -109 => {
                t.region = Some((self.kind.clone(), self.value.clone()));
                self.value = text(
                    &t.values[if self.kind == "PinColor" {
                        "区域限制"
                    } else {
                        "查找区域"
                    }],
                )
                .into();
                self.kind = "PinArea".into();
                return json!({"op":"region"});
            }
            -110 => t.expanded = !t.expanded,
            -111 => {
                t.row = (t.row + 1) % t.rows.len();
                t.values = t.original();
                t.result = Value::Null
            }
            -112 if t.rows[t.row]["name"] == "OCR 测试" => {
                let count = t.ocr_matches().len().max(1);
                t.ocr_index = (t.ocr_index + 1) % count;
                t.result["clicked"] = json!(false);
            }
            -112 => {
                let count = t.result["hits"].as_array().map_or(1, Vec::len).max(1);
                t.result["clicked"] = json!(false);
                t.result["selected"] = json!((n(&t.result["selected"]) as usize + 1) % count)
            }
            -199..=-120 => {
                let Some(k) = t.actions.get((-id - 120) as usize).cloned() else {
                    return self.draw();
                };
                let current = text(&t.active()[&k]).to_owned();
                let field = &t.rows[t.row]["fields"][&k];
                let options = if k == "模型" {
                    &t.models
                } else {
                    &field["options"]
                };
                if let Some(opts) = options.as_array().filter(|v| !v.is_empty()) {
                    let index = opts
                        .iter()
                        .position(|v| *v == current)
                        .map_or(0, |i| (i + 1) % opts.len());
                    let next = text(&opts[index]).to_owned();
                    if field["multi"] == true {
                        return json!({"op":"testChoice","list":opts,"name":k,"value":current,"multi":true});
                    }
                    if opts.len() > 2 || k == "模型" {
                        return json!({"op":"testChoice","list":opts,"name":k,"value":current});
                    }
                    t.set(&k, &next)
                } else if matches!(k.as_str(), "颜色复核" | "原图复核" | "精确身份") {
                    t.set(&k, if current == "true" { "false" } else { "true" })
                } else if k != "模型" {
                    return json!({"op":"testEdit","name":k,"value":current});
                }
            }
            ..=-10000 => {
                let Some(value) = t.result["hits"][(id.unsigned_abs() - 10000) as usize]["text"]
                    .as_str()
                    .map(str::to_owned)
                else {
                    return self.draw();
                };
                if !t.values["文本"].is_null() {
                    t.set("文本", &value)
                }
            }
            -299..=-200 => {
                let value = text(&t.result["hits"][(-id - 200) as usize]["text"]).to_owned();
                t.set("文本", &value)
            }
            -399..=-300 => {
                t.row = (-id - 300) as usize;
                t.values = t.original();
                t.choose = false
            }
            _ => {}
        }
        self.draw()
    }
    fn test_draw(&mut self, items: &mut Vec<Value>, w: i32, _surface: i32, ink: i32) -> i32 {
        self.vision_draw(items, w, ink)
    }
}

#[cfg(test)]
#[test]
fn recognition_draft_validation_and_cancel() {
    let mut p = Picker::default();
    let mut graph = Graph::default();
    graph.add(Action::from_def(index("FIND_IMAGE")));
    graph.popup = key(0, field(6, VALUE));
    let mut init: Value = serde_json::from_str(&graph.screen_request()).unwrap();
    init["op"] = json!("init");
    init["w"] = json!(1080);
    init["h"] = json!(2400);
    init["d"] = json!(3);
    assert_eq!(p.event(&init)["op"], "draw");
    assert!(p.buttons.iter().any(|b| b.1 == -113));
    assert_eq!(p.button(-113)["op"], "recognize");
    p.event(&json!({"op":"tested","hits":[]}));
    assert!(p.buttons.iter().any(|b| b.1 == -100));
    p.button(-100);
    p.event(&json!({"op":"parameter","name":"相似度","value":""}));
    assert_eq!(p.button(-101)["op"], "draw");
    assert!(p.test.error);
    p.event(&json!({"op":"back"}));
    assert_eq!(p.test.values["相似度"], "80");
    p.button(-100);
    p.button(-105);
    assert_eq!(p.button(-101)["params"]["相似度"], "81");
    assert_eq!(p.button(2)["applied"]["values"]["相似度"], "81");
}

// 找图测试面板按原布局的 264dp 排列。内容区滚动，页头和页脚保持固定。
struct VisionSheet {
    d: f32,
    ink: i32,
    sub: i32,
    line: i32,
    bg: i32,
    primary: i32,
    on: i32,
    items: Vec<Value>,
    buttons: Vec<([i32; 4], i32)>,
}
impl VisionSheet {
    fn px(&self, x: i32) -> i32 {
        (self.d * x as f32).round() as i32
    }
    fn fill(&mut self, [x, y, w, h]: [i32; 4], color: i32, r: i32) {
        self.items.push(json!([
            "fill",
            self.px(x),
            self.px(y),
            self.px(x + w),
            self.px(y + h),
            color,
            r
        ]))
    }
    fn outline(&mut self, [x, y, w, h]: [i32; 4], color: i32, r: i32) {
        self.fill([x, y, w, h], color, r);
        self.fill([x + 1, y + 1, w - 2, h - 2], self.bg, r - 1)
    }
    fn label(&mut self, x: i32, y: i32, w: i32, s: &str, size: i32, c: i32) {
        self.items.push(json!([
            "text",
            self.px(x),
            self.px(y),
            s,
            size,
            c,
            self.px(w)
        ]))
    }
    fn icon(&mut self, x: i32, y: i32, name: &str, color: i32) {
        self.items
            .push(json!(["icon", self.px(x), self.px(y), name, color]))
    }
    fn hit(&mut self, [x, y, w, h]: [i32; 4], id: i32) {
        if id != 0 {
            self.buttons
                .push(([self.px(x), self.px(y), self.px(x + w), self.px(y + h)], id))
        }
    }
    fn pill(&mut self, b: [i32; 4], id: i32, s: &str, checked: bool) {
        let [x, y, w, h] = b;
        if checked {
            self.fill(b, self.primary, if h == 36 { 18 } else { 12 })
        } else {
            self.outline(b, self.line, h / 2)
        }
        self.hit(b, id);
        self.label(
            x + w / 2,
            y + h / 2,
            w - 4,
            s,
            if h == 36 { 13 } else { 11 },
            if id == 0 {
                self.line
            } else if checked {
                self.on
            } else {
                self.sub
            },
        )
    }
    fn field(&mut self, y: i32, s: &str) {
        let width = s.chars().count() as i32 * 12;
        self.label(8 + width / 2, y, width + 4, s, 12, self.sub)
    }
    fn settings(&mut self, t: &mut RecognitionPanel) -> i32 {
        let v = t.draft.clone();
        let mode = text(&v["识别方式"]);
        self.field(68, "相似度阈值");
        for (x, id) in [(126, -104), (238, -105)] {
            self.fill([x - 14, 54, 28, 28], self.line, 14);
            self.fill([x - 7, 67, 14, 2], self.ink, 1);
            if id == -105 {
                self.fill([x - 1, 61, 2, 14], self.ink, 1)
            }
            self.hit([x - 17, 46, 34, 44], id)
        }
        self.outline(
            [144, 44, 60, 48],
            if t.error { 0xb3261e } else { 0x797979 },
            12,
        );
        self.label(174, 68, 54, text(&v["相似度"]), 17, self.ink);
        self.label(210, 68, 12, "%", 12, self.sub);
        t.actions.push("相似度".into());
        self.hit([144, 44, 60, 48], -120);
        let mut y = 98;
        if t.error {
            self.label(132, y + 7, 240, "请输入 0–100 的整数", 12, 0xb3261e);
            y += 20
        }
        let keys = RecognitionPanel::visible_options(&v);
        for k in keys {
            let current = text(&v[k]);
            if matches!(k, "原图复核" | "颜色复核") {
                let checked = current == "true";
                let id = -120 - t.actions.len() as i32;
                t.actions.push(k.into());
                self.field(y + 22, k);
                if checked {
                    self.fill([204, y + 6, 52, 32], self.primary, 16);
                    self.fill([228, y + 10, 24, 24], self.on, 12)
                } else {
                    self.fill([204, y + 6, 52, 32], 0x797979, 16);
                    self.fill([206, y + 8, 48, 28], self.bg, 14);
                    self.fill([212, y + 14, 16, 16], 0x797979, 8)
                }
                self.hit([204, y, 52, 44], id);
                y += 44;
                continue;
            }
            let level = k == "层数（0 自动）";
            let scales = k == "模板比例";
            let options = if level {
                vec!["自动", "1", "2", "3", "4"]
            } else {
                t.rows[t.row]["fields"][k]["options"]
                    .as_array()
                    .into_iter()
                    .flatten()
                    .map(text)
                    .collect()
            };
            let mut x = 76;
            if scales {
                self.field(y + 10, k);
                let hint = if mode == "多尺度识别" {
                    "留空使用 0.8、1.0、1.2 倍"
                } else {
                    "留空使用原尺寸"
                };
                let width = hint.chars().count() as i32 * 11;
                self.label(76 + width / 2, y + 10, width + 4, hint, 11, self.sub);
                x = 8;
                y += 20;
            } else {
                self.field(y + 15, if level { "金字塔层数" } else { k })
            }
            let count = options.len() as i32;
            for (j, opt) in options.into_iter().enumerate() {
                let val = if level { j.to_string() } else { opt.into() };
                let id = -400 - t.choices.len() as i32;
                let l = x + (256 - x) * j as i32 / count;
                let r = x + (256 - x) * (j as i32 + 1) / count;
                self.pill(
                    [l + 3, y, r - l - 3, 30],
                    id,
                    opt,
                    current.lines().any(|v| v == val),
                );
                t.choices.push((k.into(), val))
            }
            y += 34;
        }
        y + 50
    }
    fn preview(&mut self, t: &mut RecognitionPanel, full: bool) -> i32 {
        t.actions.push("识别方式".into());
        self.pill(
            [8, 46, 121, 30],
            -120,
            &format!("{}  ⌄", text(&t.values["识别方式"])),
            false,
        );
        self.pill([135, 46, 121, 30], -100, "", false);
        self.label(
            190,
            61,
            92,
            &format!("阈值 {}%", text(&t.values["相似度"])),
            12,
            self.sub,
        );
        self.icon(224, 61, "edit", self.sub);
        let mut y = 81;
        if t.rows[t.row]["fields"]
            .as_object()
            .is_some_and(|m| m.values().any(|v| v["linked"] == true))
        {
            self.label(
                132,
                y + 9,
                246,
                "连线值在运行时确定，预览使用卡片本地值和当前屏幕",
                9,
                self.sub,
            );
            y += 20
        }
        self.pill([8, y, 47, 30], -108, "全屏", full);
        self.pill([60, y, 47, 30], -114, "区域", !full);
        self.pill([111, y, 73, 30], -109, "框选区域", false);
        self.icon(
            202,
            y + 15,
            "copy",
            if full && t.last_area.is_empty() {
                self.line
            } else {
                self.sub
            },
        );
        self.hit([185, y - 2, 34, 34], -115);
        self.icon(238, y + 15, "content_paste", self.sub);
        self.hit([221, y - 2, 34, 34], -116);
        y += 37;
        let result = &t.result;
        let hits = result["hits"]
            .as_array()
            .map(Vec::as_slice)
            .unwrap_or_default();
        let idx = n(&result["selected"]).max(0) as usize;
        let hit = hits.get(idx);
        let title = hit.map_or_else(
            || "未命中".into(),
            |r| {
                format!(
                    "命中 ({}, {})",
                    (n(&r[0]) + n(&r[2])) / 2,
                    (n(&r[1]) + n(&r[3])) / 2
                )
            },
        );
        self.fill(
            [8, y, 248, 107],
            if self.bg == 0xe6e6e6 {
                0xf9f9f9
            } else {
                0x252529
            },
            12,
        );
        self.fill([131, y + 6, 1, 95], self.line, 0);
        self.label(70, y + 13, 115, "目标图片", 11, self.sub);
        self.label(194, y + 13, 118, &title, 11, self.ink);
        self.items.push(json!([
            "image",
            self.px(32),
            self.px(y + 25),
            self.px(108),
            self.px(y + 101)
        ]));
        if hit.is_some() {
            self.items.push(json!([
                "match",
                self.px(156),
                self.px(y + 25),
                self.px(232),
                self.px(y + 101),
                idx
            ]))
        }
        y += 110;
        if hits.len() > 1 {
            self.next_target(264, y + 1, idx, hits.len());
            y += 48
        }
        let elapsed = n(&result["elapsed"]);
        let status = if let Some(err) = result["error"].as_str() {
            format!("{err} · {elapsed} ms")
        } else if let Some(h) = hit {
            let scale = h[5].as_f64().unwrap_or(100.) / 100.;
            format!("相似度 {}% · {elapsed} ms · ×{scale:.2}", n(&h[4]))
        } else {
            format!("未命中 · {elapsed} ms")
        };
        self.label(132, y + 10, 248, &status, 13, self.sub);
        y += 24;
        // 只展示引擎实际返回的阶段耗时。
        for line in text(&result["timings"]).lines().filter(|s| !s.is_empty()) {
            self.label(132, y + 8, 248, line, 11, self.sub);
            y += 16;
        }
        for row in result["bench"].as_array().into_iter().flatten() {
            let info = if row["p50"].is_null() {
                format!(
                    "{} · {}% · {} ms · {} 项",
                    text(&row["mode"]),
                    n(&row["score"]),
                    n(&row["elapsed"]),
                    n(&row["count"])
                )
            } else {
                format!(
                    "{} · {} ms · 命中 {} 次",
                    text(&row["mode"]),
                    n(&row["elapsed"]),
                    n(&row["count"])
                )
            };
            self.label(132, y + 9, 248, &info, 12, self.sub);
            y += 18;
            if row["p50"].is_null() {
                continue;
            }
            let stats = format!(
                "P50 {} ms · P95 {} ms · 变化 {} 次",
                row["p50"],
                row["p95"],
                n(&row["changed"])
            );
            self.label(132, y + 9, 248, &stats, 11, self.sub);
            y += 18;
        }
        if let Some(same) = result["same"]
            .as_bool()
            .or_else(|| result["bench"][0]["same"].as_bool())
        {
            self.label(
                132,
                y + 9,
                248,
                if same {
                    "两种引擎结果一致"
                } else {
                    "两种引擎结果不同"
                },
                12,
                self.sub,
            );
            y += 18;
        }
        if result["progress"].is_number() {
            self.pill(
                [8, y, 248, 30],
                -118,
                &format!("停止测速  {}/{}", result["progress"], result["runs"]),
                false,
            )
        } else {
            self.pill([8, y, 248, 30], -117, "同帧测速", false)
        }
        y += 36;
        if t.bench_options {
            self.pill([8, y, 248, 30], -500, "同帧对比两种引擎", false);
            y += 34;
            for (i, count) in [10, 100, 1000].iter().enumerate() {
                self.pill(
                    [8, y, 248, 30],
                    -501 - i as i32,
                    &format!("同帧连续 {count} 次"),
                    false,
                );
                y += 34
            }
        }
        self.pill([8, y, 121, 36], -106, "", true);
        self.icon(39, y + 18, "refresh", self.on);
        self.label(78, y + 18, 65, "重新识别", 12, self.on);
        self.pill([135, y, 121, 36], -107, "", false);
        self.icon(163, y + 18, "icon_touch_app", self.sub);
        self.label(204, y + 18, 72, "识别并点击", 12, self.sub);
        y + 82
    }
}
impl Picker {
    // 将滚动偏移同时用于图元和命中区，面板之外不拦截触摸。
    fn vision_draw(&mut self, items: &mut Vec<Value>, w: i32, ink: i32) -> i32 {
        let t = &mut self.test;
        t.choices.clear();
        t.actions.clear();
        let width = t.panel_width();
        let mut v = VisionSheet {
            d: self.d.min(w as f32 / width as f32),
            ink,
            sub: if self.dark { 0xd5d3d8 } else { 0x47464f },
            line: if self.dark { 0x747278 } else { 0xcecece },
            bg: if self.dark { 0x333337 } else { 0xe6e6e6 },
            primary: if self.dark { 0xeeeeee } else { 0 },
            on: if self.dark { 0x19191b } else { 0xffffff },
            items: vec![],
            buttons: vec![],
        };
        let full = crate::recognition::area(text(&t.values["查找区域"]), self.w, self.h)
            .is_none_or(|r| r == [0, 0, self.w, self.h]);
        let total = if t.choose {
            let mut y = 46;
            for (i, a) in t.rows.iter().take(100).enumerate() {
                v.pill(
                    [8, y, 248, 36],
                    -300 - i as i32,
                    &format!("{} ({}, {})", text(&a["title"]), a["pos"][0], a["pos"][1]),
                    false,
                );
                y += 40;
            }
            y + 46
        } else if t.rows[t.row]["name"] == "OCR 测试" {
            v.ocr(t)
        } else if width != 264 {
            v.other_test(t, &self.value)
        } else if t.edit {
            v.settings(t)
        } else {
            v.preview(t, full)
        };
        let height = total.min(((self.h as f32 / v.d) as i32 - 80).max(150));
        let h = v.px(height);
        let top = v.px(44);
        let foot = v.px(height - if t.edit { 50 } else { 46 });
        self.test_scroll = self.test_scroll.clamp(0, v.px(total - height));
        items.push(json!(["fill", 0, 0, w, h, v.bg, 16]));
        for mut cmd in v.items.drain(..) {
            let rect = !matches!(text(&cmd[0]), "icon" | "text");
            let cy = n(&cmd[2]) - self.test_scroll;
            let bottom = if rect {
                n(&cmd[4]) - self.test_scroll
            } else {
                cy
            };
            if bottom < top || cy > foot {
                continue;
            }
            cmd[2] = json!(cy);
            if rect {
                cmd[4] = json!(bottom)
            }
            items.push(cmd)
        }
        for (mut b, id) in v.buttons.drain(..) {
            b[1] = (b[1] - self.test_scroll).max(top);
            b[3] = (b[3] - self.test_scroll).min(foot);
            if b[3] > b[1] {
                self.buttons.push((b, id))
            }
        }
        if total > height {
            v.fill([0, 0, width, 44], v.bg, 16);
            v.fill([0, 22, width, 22], v.bg, 0);
            v.fill([0, height - 46, width, 46], v.bg, 16);
            v.fill([0, height - 46, width, 23], v.bg, 0);
        }
        if t.edit {
            v.label(41, 26, 74, text(&t.draft["识别方式"]), 16, v.ink);
            v.icon(162, 26, "icon_zoom_in_map", v.sub);
            v.hit([144, 8, 36, 36], 5);
            v.label(218, 26, 76, "恢复卡片值", 12, v.sub);
            v.hit([181, 8, 76, 36], -103);
            v.pill([8, height - 46, 96, 36], -102, "取消", false);
            v.pill([110, height - 46, 146, 36], -101, "应用并识别", true)
        } else if t.choose || width != 264 || t.rows[t.row]["name"] == "OCR 测试" {
            let title = if t.choose {
                "选择测试卡片"
            } else {
                text(&t.rows[t.row]["name"])
            };
            let size = match title {
                "控件测试" | "颜色测试" => 66,
                "OCR 测试" => 74,
                _ => 98,
            };
            v.label(8 + size / 2, 26, size + 5, title, 16, v.ink)
        } else {
            v.label(41, 26, 72, "找图测试", 16, v.ink);
            v.pill([99, 11, 81, 30], -100, "", false);
            v.icon(114, 26, "icon_settings", v.sub);
            v.label(148, 26, 52, "识别参数", 12, v.sub)
        }
        items.extend(v.items);
        self.buttons.extend(v.buttons);
        h
    }
}

#[cfg(test)]
mod vision_panel_tests {
    use super::*;
    fn picker() -> Picker {
        let mut p = Picker::default();
        let mut graph = Graph::default();
        graph.add(Action::from_def(index("FIND_IMAGE")));
        graph.popup = key(0, field(6, VALUE));
        let mut init: Value = serde_json::from_str(&graph.screen_request()).unwrap();
        init["op"] = json!("init");
        init["w"] = json!(1080);
        init["h"] = json!(1920);
        init["d"] = json!(2);
        p.event(&init);
        p.button(-113);
        p.event(&json!({"op":"tested","hits":[[100,100,124,124,100,100]],"elapsed":7}));
        p
    }
    fn choice(p: &mut Picker, k: &str, v: &str) {
        let idx = p
            .test
            .choices
            .iter()
            .position(|(key, value)| k == key && value == v)
            .unwrap();
        p.button(-400 - idx as i32);
    }
    #[test]
    fn vision_smart_and_advanced_options() {
        let mut p = picker();
        let smart = p.button(-100);
        assert_eq!(smart["w"], 528);
        assert_eq!(smart["h"], 364);
        choice(&mut p, "识别偏好", "均衡");
        assert_eq!(p.test.draft["识别偏好"], "均衡");
        p.button(-102);
        assert_eq!(p.test.values["识别偏好"], "精度优先");
        p.test.set("识别方式", "高级组合");
        p.button(-100);
        choice(&mut p, "匹配算法", "边缘");
        choice(&mut p, "搜索策略", "降采样");
        choice(&mut p, "加速倍率", "两倍");
        choice(&mut p, "边缘灵敏度", "中");
        choice(&mut p, "模板比例", "1.2 倍");
        choice(&mut p, "模板比例", "0.8 倍");
        assert_eq!(p.test.draft["模板比例"], "0.8 倍\n1.2 倍");
        choice(&mut p, "模板比例", "1.2 倍");
        assert_eq!(p.test.draft["模板比例"], "0.8 倍");
        assert_eq!(p.test.actions[1], "颜色复核");
        p.button(-121);
        assert_eq!(p.test.draft["颜色复核"], "true");
        choice(&mut p, "匹配算法", "灰度");
        assert_eq!(p.test.actions[1], "原图复核");
        assert_eq!(p.button(-101)["op"], "recognize");
        assert!(p.test.applied()["values"]["边缘灵敏度"].is_null());
    }
    #[test]
    fn vision_preview_two_images_scope_and_bench() {
        let mut p = picker();
        let scene = p.draw();
        for tag in ["image", "match"] {
            assert!(scene["items"]
                .as_array()
                .unwrap()
                .iter()
                .any(|cmd| cmd[0] == tag));
        }
        p.test.set("查找区域", "1080(1,2,80,99)");
        assert_eq!(p.button(-108)["rect"], json!([0, 0, 1080, 1920]));
        assert_eq!(p.button(-115)["value"], "1080(1,2,80,99)");
        assert_eq!(p.button(-114)["rect"], json!([1, 2, 80, 99]));
        assert_eq!(p.button(-116)["op"], "pasteArea");
        for (i, runs) in [0, 10, 100, 1000].into_iter().enumerate() {
            p.button(-117);
            let job = p.button(-500 - i as i32);
            assert_eq!(job["runs"], runs);
            assert_eq!(job["bench"], true);
            assert_eq!(job["touch"], false);
        }
        assert_eq!(p.button(-118)["op"], "benchStop");
    }
    #[test]
    fn landscape_settings_keep_footer_and_clip_hit_regions() {
        let mut p = picker();
        p.h = 720;
        p.dark = true;
        p.test.set("识别方式", "高级组合");
        p.button(-100);
        choice(&mut p, "匹配算法", "边缘");
        choice(&mut p, "搜索策略", "降采样");
        p.test_scroll = 99999;
        let scene = p.draw();
        assert!(p.test_scroll > 0);
        let height = n(&scene["h"]);
        assert!(height <= 560);
        assert!(p.buttons.iter().any(|(_, id)| *id == -101));
        assert!(p.buttons.iter().all(|(r, _)| r[1] >= 0 && r[3] <= height));
        p.button(-102);
        assert_eq!(p.test_scroll, 0)
    }
}

impl VisionSheet {
    // 多命中时按红框位置显示序号，点按后切到下一项。
    fn next_target(&mut self, width: i32, y: i32, idx: usize, total: usize) {
        self.pill([8, y, width - 16, 40], -112, "", false);
        self.label(
            width / 2,
            y + 20,
            width - 20,
            &format!("红框 {}/{}  ·  下一项", idx + 1, total),
            14,
            self.sub,
        );
    }
    fn round_icon(&mut self, x: i32, y: i32, id: i32, name: &str) {
        self.fill([x - 14, y - 14, 28, 28], self.primary, 14);
        self.icon(x, y, name, self.on);
        self.hit([x - 17, y - 17, 34, 34], id);
    }
    // Material 离散滑杆。原版步长为 1，刻度按可用宽度抽样。
    fn slider(&mut self, y: i32, k: &str, s: &str, width: i32) {
        let value = s.parse::<i32>().unwrap_or(0).clamp(0, 100);
        self.label(
            width / 2,
            y + 7,
            230,
            &format!("{k}：{value}"),
            14,
            self.ink,
        );
        let x = 30 + ((width - 60) * value + 50) / 100;
        if x > 27 {
            self.fill([22, y + 24, x - 28, 16], self.primary, 5)
        }
        if x < width - 30 {
            self.fill([x + 6, y + 24, width - 28 - x, 16], self.line, 5)
        }
        for i in 0..=25 {
            let px = 30 + ((width - 60) * i + 12) / 25;
            if (px - x).abs() > 6 {
                self.fill(
                    [px - 2, y + 30, 4, 4],
                    if px < x { self.on } else { self.ink },
                    2,
                )
            }
        }
        self.fill([x - 2, y + 10, 4, 44], self.primary, 2);
        self.hit([10, y + 11, width - 20, 44], -119);
    }
    fn other_test(&mut self, t: &mut RecognitionPanel, path: &str) -> i32 {
        let name = text(&t.rows[t.row]["name"]);
        let color = name == "颜色测试";
        let width = t.panel_width();
        let mut y = 48;
        if color {
            self.slider(y, "相似度", text(&t.values["相似度"]), width);
            y += 67;
            if !t.values["区域限制"].is_null() {
                self.pill([31, y, 88, 40], -108, "全屏", false);
                self.pill([121, y, 104, 40], -109, "重选区域", false);
                y += 52;
            }
        } else {
            let exact = name == "控件测试";
            self.outline([8, 54, 288, 82], self.sub, 4);
            let hint = if exact {
                "控件身份 · 每行一层"
            } else {
                "控件路径"
            };
            for (i, line) in (if path.is_empty() { hint } else { path })
                .lines()
                .take(3)
                .enumerate()
            {
                let w = (line.chars().count() as i32 * 12).min(256);
                self.label(24 + w / 2, 79 + i as i32 * 18, w + 4, line, 12, self.sub);
            }
            self.hit([8, 54, 288, 82], -504);
            y = 144;
            if exact {
                t.actions.push("精确身份".into());
                let on = t.values["精确身份"] == "true";
                self.label(37, y + 16, 60, "精确身份", 14, self.ink);
                self.fill(
                    [244, y, 52, 32],
                    if on { self.primary } else { self.sub },
                    16,
                );
                if !on {
                    self.fill([246, y + 2, 48, 28], self.bg, 14)
                }
                self.fill(
                    [if on { 272 } else { 252 }, y + 8, 16, 16],
                    if on { self.on } else { self.sub },
                    8,
                );
                self.hit([8, y, 288, 32], -120);
                y += 48
            }
        }
        let hits = t.result["hits"]
            .as_array()
            .map(Vec::as_slice)
            .unwrap_or_default();
        let idx = n(&t.result["selected"]).max(0) as usize;
        if color && hits.len() > 1 {
            self.next_target(width, y + 4, idx, hits.len());
            y += 48;
        }
        let status = if let Some(err) = t.result["error"].as_str() {
            err.into()
        } else if t.result.is_null() {
            "待识别".into()
        } else if let Some(hit) = hits.get(idx) {
            format!(
                "已找到 ({}, {})",
                (n(&hit[0]) + n(&hit[2])) / 2,
                (n(&hit[1]) + n(&hit[3])) / 2
            )
        } else {
            "未找到匹配结果".into()
        };
        let status = if t.result["clicked"] == true {
            format!("{status} · 已点击")
        } else {
            status
        };
        let sw = (status.chars().count() as i32 * 12).min(width - 16);
        self.label(
            if color { 128 } else { 8 + sw / 2 },
            y + 8,
            sw + 2,
            &status,
            12,
            self.sub,
        );
        y += 18;
        if let Some(hit) = hits.get(idx).filter(|_| !color) {
            let info = &t.result["nodeDetails"][idx];
            let field = |k: &str| info[k].as_str().filter(|v| !v.is_empty()).unwrap_or("—");
            let summary = format!(
                "文本  {}\n描述  {}\n{}\nID  {}\n中心 ({}, {})  {}",
                field("text"),
                field("desc"),
                field("clazz"),
                field("id"),
                (n(&hit[0]) + n(&hit[2])) / 2,
                (n(&hit[1]) + n(&hit[3])) / 2,
                if info["clickable"] == true {
                    "可点击"
                } else {
                    "不可点击"
                }
            );
            let lines = result_lines(&summary, 272, 12);
            let h = lines.len().min(6) as i32 * 16;
            self.fill(
                [8, y, 288, h + 64],
                if self.primary == 0 {
                    0xf7f7f7
                } else {
                    0x29282e
                },
                12,
            );
            for (j, (line, tw)) in lines.into_iter().take(6).enumerate() {
                self.label(16 + tw / 2, y + 16 + j as i32 * 16, tw, line, 12, self.ink)
            }
            y += h + 12;
            let multi = hits.len() > 1;
            let label = if multi {
                format!("属性 {}/{}", idx + 1, hits.len())
            } else {
                "查看属性".into()
            };
            let bw = if multi { 136 } else { 272 };
            self.fill([16, y, bw, 40], self.bg, 20);
            self.label(16 + bw / 2, y + 20, bw, &label, 14, self.ink);
            self.hit([16, y, bw, 40], -505);
            if multi {
                self.pill([152, y, 136, 40], -112, "下一项", false)
            }
            y += 56;
        }
        {
            if !hits.is_empty() {
                self.items.push(json!([
                    "match",
                    self.px(8),
                    self.px(y),
                    self.px(width - 86),
                    self.px(y + 56),
                    idx
                ]))
            }
            self.round_icon(width - 62, y + 30, -106, "icon_image");
            self.round_icon(width - 26, y + 30, -107, "icon_touch_app");
            y += 60
        }
        y + 46
    }
}
#[cfg(test)]
#[test]
fn picker_test_slider_and_node_edit_targets() {
    for (name, kind, key) in [
        ("OCR 测试", "PinImage", "置信度"),
        ("颜色测试", "PinColor", "相似度"),
        ("控件测试", "PinNodePathString", "精确身份"),
        ("正则路径测试", "PinNodePathTextString", ""),
    ] {
        let mut p = Picker::default();
        let init = json!({"op":"init","w":1080,"h":1920,"d":2,"kind":kind,"value":"","models":["PaddleOcr"],"test":[{"name":name,"fields":{key:{"value":"75"}}}]});
        p.event(&init);
        p.test.testing = true;
        let scene = p.draw();
        if kind.starts_with("PinNode") {
            assert_eq!(scene["w"], 608);
            assert_eq!(p.button(-504)["op"], "testEdit");
            let title = if key.is_empty() {
                "控件路径"
            } else {
                "控件身份"
            };
            assert_eq!(p.button(-504)["name"], title);
            assert_eq!(p.button(-107)["touch"], true);
        } else {
            assert_eq!(scene["w"], if kind == "PinImage" { 528 } else { 512 });
            let slider = p.buttons.iter().find(|(_, id)| *id == -119).unwrap().0;
            let y = (slider[1] + slider[3]) / 2;
            let width = n(&scene["w"]);
            for (action, x, expected) in
                [(0, 60, "0"), (2, width / 2, "50"), (1, width - 60, "100")]
            {
                p.event(&json!({"op":"touch","a":action,"x":x,"y":y}));
                assert_eq!(p.test.values[key], expected);
            }
            assert_eq!(p.button(-106)["touch"], false)
        }
    }
}

#[cfg(test)]
#[test]
fn ocr_text_changes_reuse_rows_and_pin_trial_target() {
    let mut p = Picker::default();
    p.event(&json!({"op":"init","w":1080,"h":1920,"d":2,"kind":"PinImage","models":["OCR"],"test":[{"name":"OCR 测试","fields":{"文本":{"value":"x"}}}]}));
    p.test.testing = true;
    p.event(&json!({"op":"tested","hits":[{"text":"ABC 123","confidence":90,"left":10,"top":20,"right":110,"bottom":80}]}));
    assert_ne!(p.button(-107)["op"], "recognize");
    p.test.set("文本", "^abc [0-9]+");
    let cfg = p.button(-107);
    assert_eq!(cfg["ocrAnchor"]["text"], "ABC 123");
    assert_eq!(cfg["touch"], true);
    p.button(-200);
    assert_eq!(p.test.values["文本"], "ABC 123");
    assert!(p.test.ocr_hit().is_some());
}

impl VisionSheet {
    // 图片模式头部保留原图；选区模式用同一组参数，省去图片行。
    fn ocr(&mut self, t: &mut RecognitionPanel) -> i32 {
        let w = t.panel_width();
        let cx = w / 2;
        let mut y = 48;
        if t.image_preview {
            self.items.push(json!([
                "image",
                self.px(8),
                self.px(44),
                self.px(w - 8),
                self.px(140)
            ]));
            y += 96
        } else if t.result["areaImage"] == true {
            self.items.push(json!([
                "match",
                self.px(8),
                self.px(44),
                self.px(w - 8),
                self.px(140),
                0
            ]));
            y += 96;
        }
        let query = t.values["文本"].as_str();
        if t.rows[t.row]["fields"]["文本"]["linked"] == true {
            self.label(
                cx,
                y + 9,
                w - 16,
                "仅保存本地文本，运行时以连线为准",
                11,
                self.sub,
            );
            y += 20;
        }
        t.actions.push("模型".into());
        let enabled = t.models[0].is_string();
        self.outline([8, y, w - 52, 40], self.line, 16);
        self.label(
            cx - 18,
            y + 20,
            w - 60,
            if enabled {
                text(&t.values["模型"])
            } else {
                "需要Ocr模型"
            },
            14,
            self.sub,
        );
        if enabled {
            self.hit([8, y, w - 52, 40], -120);
            self.round_icon(w - 26, y + 14, -106, "icon_text_fields")
        } else {
            self.fill([w - 40, y, 28, 28], self.line, 12);
            self.icon(w - 26, y + 14, "icon_text_fields", self.sub)
        }
        y += 55;
        self.slider(y, "置信度", text(&t.values["置信度"]), w);
        y += 64;
        let hits = t.result["hits"]
            .as_array()
            .map(Vec::as_slice)
            .unwrap_or_default();
        if query.is_some() {
            t.actions.push("文本".into());
        }
        t.raw_limit = 0;
        let matches = t.ocr_matches();
        let hit = matches.get(t.ocr_index).copied();
        let can_touch =
            hit.is_some_and(|r| n(&r["right"]) > n(&r["left"]) && n(&r["bottom"]) > n(&r["top"]));
        if let Some(q) = query {
            let box_w = w - 16;
            self.outline([8, y, box_w, 53], 0x797979, 12);
            if q.is_empty() {
                self.label(52, y + 27, 68, "待查文本", 14, self.sub)
            } else {
                self.fill([20, y - 7, 58, 14], self.bg, 0);
                self.label(49, y, 56, "待查文本", 12, self.sub);
                let tw = (q
                    .chars()
                    .map(|c| if c.is_ascii() { 8 } else { 14 })
                    .sum::<i32>()
                    + 2)
                .min(box_w - 28);
                self.label(24 + tw / 2, y + 27, tw, q, 14, self.ink)
            }
            self.hit([8, y, box_w, 53], -121);
            y += 54;
            if matches.len() > 1 {
                self.next_target(w, y + 5, t.ocr_index, matches.len());
                y += 48;
            }
            if can_touch {
                self.pill([8, y + 5, w - 16, 40], -107, "", false);
                self.label(cx, y + 25, w - 24, "测试匹配并点击", 14, self.sub);
                y += 48;
            }
        }
        let raw = hits.first().map_or("", |r| text(&r["text"])).trim();
        let short = hits.len() == 1 && raw.encode_utf16().count() <= 16 && !raw.contains('\n');
        let status = if let Some(err) = t.result["error"].as_str() {
            err.to_owned()
        } else if t.result.is_null() {
            "待识别".into()
        } else if hits.is_empty() {
            if query.is_some() {
                "没有达到置信度要求的文字"
            } else {
                "未找到匹配结果"
            }
            .into()
        } else if query.is_none() {
            if short {
                raw.to_owned()
            } else {
                format!("识别结果 · {} 条", hits.len())
            }
        } else if let Some(hit) = hit {
            format!("已匹配 · 置信度 {}%", n(&hit["confidence"]))
        } else if query == Some("") {
            "未判断匹配".into()
        } else {
            "未匹配".into()
        };
        let status = if t.result["clicked"] == true {
            format!("{status} · 已点击")
        } else {
            status
        };
        self.label(cx, y + 9, w - 16, &status, 12, self.sub);
        y += 19;
        if let Some(row) = hit {
            self.fill(
                [8, y, w - 16, 38],
                if self.bg == 0xe6e6e6 {
                    0xe1e1e1
                } else {
                    0x444448
                },
                16,
            );
            self.label(
                cx,
                y + 19,
                w - 24,
                &format!("✓ {}", text(&row["text"])),
                16,
                self.ink,
            );
            y += 39
        }
        let details = query.is_some() && !short && !hits.is_empty();
        if details {
            y += 4;
            self.pill([cx - 63, y, 126, 36], -110, "", false);
            self.label(
                cx - 9,
                y + 18,
                102,
                &format!(
                    "{}原文 · {} 条",
                    if t.expanded { "收起" } else { "展开" },
                    hits.len()
                ),
                12,
                self.sub,
            );
            self.icon(
                cx + 50,
                y + 18,
                if t.expanded {
                    "icon_keyboard_arrow_up"
                } else {
                    "icon_keyboard_arrow_down"
                },
                self.sub,
            );
            y += 40;
            if t.expanded {
                self.label(cx, y + 8, w - 20, "轻点原文填入待查文本", 11, self.sub);
                y += 18
            }
        }
        if !hits.is_empty()
            && (if query.is_some() {
                if short {
                    hit.is_none()
                } else {
                    t.expanded
                }
            } else {
                !short
            })
        {
            let lines: Vec<_> = hits
                .iter()
                .enumerate()
                .flat_map(|(i, r)| {
                    let parts = if let Some(measured) = r["visualLines"].as_array() {
                        measured
                            .iter()
                            .map(|line| (text(&line[0]), n(&line[1])))
                            .collect()
                    } else {
                        result_lines(text(&r["text"]), w - 38, 14)
                    };
                    parts.into_iter().map(move |(line, tw)| (i, line, tw))
                })
                .collect();
            let total = lines.len() as i32 * 20;
            let height = total.min(120);
            t.raw_limit = self.px(total - height);
            let off = ((t.raw_scroll.min(t.raw_limit) as f32) / self.d).round() as i32;
            for (row, &(i, line, tw)) in lines.iter().enumerate().skip((off / 20) as usize).take(7)
            {
                let top = y + 20 * row as i32 - off;
                if top + 10 < y || top + 10 >= y + height {
                    continue;
                }
                self.label(
                    if short { cx } else { 16 + tw / 2 },
                    top + 10,
                    tw,
                    line,
                    14,
                    self.ink,
                );
                self.hit(
                    [
                        8,
                        top.max(y),
                        w - 16,
                        (top + 20).min(y + height) - top.max(y),
                    ],
                    -10000 - i as i32,
                )
            }
            if t.raw_limit > 0 {
                let rh = (height * height / total).max(6);
                self.fill(
                    [w - 20, y + off * (height - rh) / (total - height), 4, rh],
                    0x929197,
                    0,
                )
            }
            y += height;
        }
        y + 46
    }
}

#[cfg(test)]
#[test]
fn ocr_query_summary_and_scrolled_row_taps() {
    let mut p = Picker::default();
    p.event(&json!({"op":"init","w":800,"h":1520,"d":2,"kind":"PinImage","models":["PaddleOcr","Latin"],"test":[{"name":"OCR 测试","fields":{"模型":{"value":"PaddleOcr"},"置信度":{"value":"60"},"文本":{"value":"2026"}}}]}));
    p.button(-113);
    let has = |s: &Value, label: &str| {
        s["items"]
            .as_array()
            .unwrap()
            .iter()
            .any(|c| text(&c[3]).contains(label))
    };
    let hit = p.event(&json!({"op":"tested","hits":[{"text":"TOUCH 2026","confidence":96}]}));
    assert_eq!(hit["w"], 528);
    assert!(has(&hit, "已匹配"));
    assert!(!has(&hit, "展开原文"));
    assert!(p.buttons.iter().all(|(_, id)| *id != -107));
    let miss = p.event(&json!({"op":"parameter","name":"文本","value":"2030"}));
    assert!(has(&miss, "未匹配") && has(&miss, "TOUCH 2026"));
    let mut rows:Vec<_>=(1..=12).map(|i|json!({"text":format!("测试项目 {i}"),"confidence":88,"left":10,"top":i*40,"right":60,"bottom":i*40+30})).collect();
    rows.push(json!({"text":"TOUCH 2026","confidence":96}));
    p.test.set("文本", "2026");
    let compact = p.event(&json!({"op":"tested","hits":rows}));
    let tap = |p: &mut Picker, s: &Value, label: &str| {
        let cmd = s["items"]
            .as_array()
            .unwrap()
            .iter()
            .find(|c| c[3] == label)
            .unwrap();
        let mut e = json!({"op":"touch","a":0,"x":cmd[1],"y":cmd[2]});
        p.event(&e);
        e["a"] = json!(1);
        p.event(&e)
    };
    let expanded = tap(&mut p, &compact, "icon_keyboard_arrow_down");
    assert!(has(&expanded, "轻点原文填入待查文本"));
    let picked = tap(&mut p, &expanded, "测试项目 1");
    assert!(has(&picked, "下一项"));
    assert_eq!(p.button(-107)["ocrAnchor"]["text"], "测试项目 1");
    p.button(-112);
    assert_eq!(p.button(-107)["ocrAnchor"]["text"], "测试项目 10");
    assert_eq!(p.button(-120)["op"], "testChoice");
    let r = p.buttons.iter().find(|(_, id)| *id == -10003).unwrap().0;
    let mut e = json!({"op":"touch","a":0,"x":r[0]+5,"y":r[1]+8});
    p.event(&e);
    e["a"] = json!(2);
    e["y"] = json!(r[1] - 88);
    p.event(&e);
    e["a"] = json!(1);
    p.event(&e);
    assert!(p.test.raw_scroll > 0);
    assert_eq!(p.test.values["文本"], "测试项目 1");
}

// 按可见字素换行，调用方保留识别项索引，续行与首行点按回填同一段文字。
fn result_lines(input: &str, limit: i32, size: i32) -> Vec<(&str, i32)> {
    use unicode_segmentation::UnicodeSegmentation;
    let mut rows = Vec::new();
    for paragraph in input.split('\n') {
        let line = paragraph.trim_end_matches('\r');
        let (mut start, mut width) = (0, 0);
        for (i, g) in line.grapheme_indices(true) {
            let step = match g {
                "i" | "l" | "." | "," | " " => 5,
                "W" | "M" | "@" | "m" => size,
                _ if g.is_ascii() => size * 2 / 3,
                _ if g.len() > 3 => size + 3,
                _ => size,
            };
            if i > start && width + step + 2 > limit {
                rows.push((&line[start..i], width + 2));
                start = i;
                width = 0;
            }
            width += step;
        }
        rows.push((&line[start..], width + 2));
    }
    rows
}

#[cfg(test)]
#[test]
fn test_node_summary_fold_and_restore() {
    let mut p = Picker::default();
    p.event(&json!({"op":"init","w":800,"h":1520,"d":2,"kind":"PinNodePathString","test":[{"name":"控件测试","fields":{"精确身份":{"value":"true"}}}]}));
    p.button(-113);
    let first=p.event(&json!({"op":"tested","hits":[[0,50,320,100],[40,300,160,390]],"nodeDetails":[{"text":"确定","clickable":true},{"text":"取消"}]}));
    assert!(first.to_string().contains("属性 1/2"));
    assert!(p.button(-112).to_string().contains("文本  取消"));
    let rect = p.rect;
    assert!(p.button(-505).to_string().contains("icon_close"));
    assert!(p.button(47).to_string().contains("icon_widgets"));
    p.button(47);
    assert_eq!(p.button(53)["value"], "取消");
    p.button(46);
    assert_eq!(p.rect, rect);
    assert!(!p.details.open);
    p.event(
        &json!({"op":"tested","hits":[[1,2,20,30]],"nodeIndices":[2],
        "nodeTree":[[0,0,99,99,-1,"根",{}],[1,2,20,30,0,"按钮一",{}],[1,2,20,30,0,"按钮二",{}]]}),
    );
    p.button(-505);
    assert_eq!(p.selected, Some(2));
    p.button(16);
    assert_eq!(p.selected, Some(1));
    p.button(14);
    assert_eq!(p.selected, Some(0));
    p.button(46);
    assert!(p.nodes.is_empty());
}
#[cfg(test)]
#[test]
fn wrapped_ocr_keeps_original_hit() {
    let mut p = Picker::default();
    p.event(&json!({"op":"init","w":800,"h":1520,"d":2,"kind":"PinImage","models":["PaddleOcr"],"test":[{"name":"OCR 测试","fields":{"模型":{"value":"PaddleOcr"},"置信度":{"value":"60"},"文本":{"value":"2026"}}}]}));
    p.button(-113);
    let raw = "这个识别结果需要自动换行才能完整显示全部文字\n末行点按回填原文";
    p.event(&json!({"op":"tested","hits":[{"text":raw,"confidence":99}]}));
    assert!(p.button(-110).to_string().contains("末行点按回填原文"));
    assert_eq!(p.buttons.iter().filter(|(_, id)| *id == -10000).count(), 3);
    p.button(-10000);
    assert_eq!(p.test.values["文本"], raw);
}
