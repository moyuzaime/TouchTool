//! 将 Rust 场景导为桌面预览。Android 字体和 GPU 输出单独核验。
use super::*;
use std::fmt::Write;
#[test]
#[ignore = "显式生成预览"]
fn export_scenes() {
    std::fs::create_dir_all("target/preview").unwrap();
    for (name, w, h, night, zoom) in [
        ("light", 412., 850., false, 1.),
        ("dark", 412., 850., true, 0.73),
        ("wide", 850., 410., false, 0.73),
    ] {
        let mut r = Runtime::default();
        let id = r.attach(ABI, 0, 0);
        r.zoom = zoom;
        if w > h {
            r.page = 4;
        } else if night {
            r.page = 5;
        }
        if night || w > h {
            r.text = "早间自动化".into();
            r.started = Some(Instant::now() - std::time::Duration::from_secs(73));
            r.selected = 1;
        }
        let scene = r.layout(id, w, h, 1., night, 0).unwrap();
        let mut svg = format!(
            r#"<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}" font-family="Microsoft YaHei, sans-serif" font-weight="500">"#
        );
        for item in &scene.items {
            let Rect { x, y, w, h } = item.bounds;
            let color = item.color;
            if item.size < 0. {
                // 测试预览复用 Android 原图标路径，所有已接入图标均为 960 方形视口。
                let xml = std::fs::read_to_string(format!(
                    "../android/app/src/main/res/drawable/icon_{}.xml",
                    if item.text.starts_with("app:") {
                        "apps"
                    } else {
                        item.text.trim_start_matches("icon_")
                    }
                ))
                .unwrap();
                let attr = |name: &str| {
                    xml.split_once(&format!(r#"android:{name}=""#))
                        .and_then(|(_, tail)| tail.split('"').next())
                };
                assert_eq!(attr("viewportWidth"), Some("960"));
                assert_eq!(attr("viewportHeight"), Some("960"));
                let path = attr("pathData").unwrap();
                let dy = attr("translateY").unwrap_or("0");
                writeln!(svg,r##"<svg x="{x}" y="{y}" width="{w}" height="{h}" viewBox="0 0 960 960"><path transform="translate(0 {dy})" fill="#{color:06x}" d="{path}"/></svg>"##).unwrap();
            } else if item.text.is_empty() {
                let r = item.radius;
                writeln!(svg,r##"<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}" fill="#{color:06x}"/>"##).unwrap();
            } else {
                writeln!(svg,r##"<text x="{}" y="{}" font-size="{}" text-anchor="middle" fill="#{color:06x}">{}</text>"##,x+w/2.,y+h/2.+item.size*0.35,item.size,item.text.replace('&',"&amp;").replace('<',"&lt;")).unwrap();
            }
        }
        svg.push_str("</svg>");
        std::fs::write(format!("target/preview/{name}.svg"), svg).unwrap()
    }
}
