//! 与文件卡一致，UTF-8 行号从 1 开始。删除只处理单个文件或空目录。
use super::*;
use std::{
    fs,
    io::{self, Write},
    path::Path,
};
pub(super) fn read(kind: &str, a: &str, b: &str) -> String {
    let path = Path::new(a);
    let text = || {
        if path.is_file() {
            fs::read(path)
                .map(|bytes| String::from_utf8_lossy(&bytes).into_owned())
                .unwrap_or_default()
        } else {
            String::new()
        }
    };
    match kind {
        "FILE_EXISTS" => path.exists().to_string(),
        "LIST_DIR" => json!(fs::read_dir(path)
            .into_iter()
            .flatten()
            .flatten()
            .map(|e| e.file_name().to_string_lossy().into_owned())
            .collect::<Vec<_>>())
        .to_string(),
        "READ_FILE_LINE" => text()
            .lines()
            .nth((number(b) as usize).wrapping_sub(1))
            .unwrap_or_default()
            .to_owned(),
        "READ_ALL_FILE_LINES" => json!(text().lines().collect::<Vec<_>>()).to_string(),
        _ => text(),
    }
}
fn parents(path: &Path) -> io::Result<()> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?
    }
    Ok(())
}
pub(super) fn write(kind: &str, args: &[String]) -> io::Result<()> {
    let arg = |i: usize| args.get(i).map_or("", String::as_str);
    let p = Path::new(arg(0));
    match kind {
        "CREATE_FILE" if arg(1) == "文件夹" => fs::create_dir_all(p)?,
        "CREATE_FILE" => {
            parents(p)?;
            if !p.exists() {
                fs::File::create_new(p)?;
            }
        }
        "DELETE_FILE" => {
            if p.symlink_metadata()?.is_dir() {
                fs::remove_dir(p)?
            } else {
                fs::remove_file(p)?
            }
        }
        "COPY_FILE" => {
            let dest = Path::new(arg(1));
            parents(dest)?;
            if !dest.exists() || fs::canonicalize(p)? != fs::canonicalize(dest)? {
                // 目标先写入同目录临时文件，避免硬链接指向同一文件时截断源文件。
                let tmp = dest.with_file_name(format!(
                    ".tt-copy-{}-{}",
                    std::process::id(),
                    random(0., 1e15) as u64
                ));
                let mut file = fs::File::create_new(&tmp)?;
                let result = io::copy(&mut fs::File::open(p)?, &mut file)
                    .and_then(|_| fs::rename(&tmp, dest));
                if result.is_err() {
                    let _ = fs::remove_file(&tmp);
                }
                result?;
            }
        }
        "WRITE_FILE" => {
            parents(p)?;
            if arg(2) == "追加一行" {
                writeln!(
                    fs::OpenOptions::new().create(true).append(true).open(p)?,
                    "{}",
                    arg(1)
                )?
            } else {
                fs::write(p, arg(1))?
            }
        }
        "WRITE_FILE_LINE" => {
            let data = if p.is_file() {
                fs::read_to_string(p)?
            } else {
                String::new()
            };
            let mut lines = data.lines().collect::<Vec<_>>();
            let i = (number(arg(1)) as usize).wrapping_sub(1);
            if i < lines.len() {
                if arg(3) == "删除指定行" {
                    lines.remove(i);
                } else {
                    lines[i] = arg(2)
                }
            } else if arg(3) == "写入指定行" {
                lines.push(arg(2))
            } else {
                return Ok(());
            }
            parents(p)?;
            let mut result = lines.join("\n");
            if !lines.is_empty() {
                result.push('\n')
            }
            fs::write(p, result)?;
        }
        _ => return Err(io::ErrorKind::InvalidInput.into()),
    }
    Ok(())
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn utf8_line_modes_and_non_recursive_delete() {
        let dir = std::env::temp_dir().join(format!(
            "tt-file-{}-{}",
            std::process::id(),
            random(0., 1e12) as u64
        ));
        let src = dir.join("中文.txt");
        let dst = dir.join("copy");
        let path = src.to_str().unwrap();
        let copy = dst.to_str().unwrap();
        let run = |kind: &str, args: &[&str]| {
            write(
                kind,
                &args.iter().map(|s| s.to_string()).collect::<Vec<_>>(),
            )
        };
        run("WRITE_FILE", &[path, "第一行\n", "覆盖整个文件"]).unwrap();
        run("WRITE_FILE", &[path, "第二行", "追加一行"]).unwrap();
        run("WRITE_FILE_LINE", &[path, "9", "无效", "替换指定行"]).unwrap();
        assert_eq!(read("READ_FILE_LINE", path, "2"), "第二行");
        run("WRITE_FILE_LINE", &[path, "1", "", "删除指定行"]).unwrap();
        run("COPY_FILE", &[path, copy]).unwrap();
        assert_eq!(read("READ_ALL_FILE_LINES", copy, ""), r#"["第二行"]"#);
        assert!(run("DELETE_FILE", &[dir.to_str().unwrap()]).is_err());
        run("DELETE_FILE", &[path]).unwrap();
        run("DELETE_FILE", &[copy]).unwrap();
        fs::remove_dir(dir).unwrap();
    }
}
