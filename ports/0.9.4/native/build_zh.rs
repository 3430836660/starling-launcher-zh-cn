//! Text used before native_builds::wrapped splits its input at spaces.
//! Preserve upstream results and do not treat a selected build as a loaded mod.
use super::{find, join, slice, Text};

fn literal(s: &'static str) -> Text {
    Text(s.as_ptr(), s.len())
}

#[inline(never)]
fn position(t: &[u8], phrase: &[u8]) -> Option<usize> {
    if phrase.is_empty() || t.len() < phrase.len() {
        return None;
    }
    for i in 0..=t.len() - phrase.len() {
        let mut j = 0;
        while j < phrase.len() && unsafe { *t.get_unchecked(i + j) == *phrase.get_unchecked(j) } {
            j += 1;
        }
        if j == phrase.len() {
            return Some(i);
        }
    }
    None
}

unsafe fn excerpt(t: &[u8], limit: usize) -> &[u8] {
    let mut end = t.len().min(limit);
    while end > 0 && end < t.len() && *t.get_unchecked(end) & 0xc0 == 0x80 {
        end -= 1;
    }
    t.get_unchecked(..end)
}

unsafe fn problem(out: *mut u8, head: &str, reason: &[u8], tail: &str, orig: &[u8]) -> Text {
    let part = excerpt(reason, 185);
    join(
        out,
        head.as_bytes(),
        part,
        if part.len() < reason.len() {
            "…".as_bytes()
        } else {
            tail.as_bytes()
        },
        orig,
    )
}

#[no_mangle]
pub unsafe extern "C" fn translate_build(p: *const u8, n: usize, out: *mut u8) -> Text {
    if n == 0 || n > 1024 * 1024 || p.is_null() {
        return Text(p, n);
    }
    let t = slice::from_raw_parts(p, n);
    if let Some(z) = find(t) {
        return Text(z.as_ptr(), z.len());
    }
    if t.starts_with(b"It plays from the next start.") {
        let key = b"Left out, as they didn't compile (the others play without them): ";
        if let Some(i) = position(t, key) {
            let rest = t.get_unchecked(i + key.len()..);
            if position(rest, b"sophisticatedcore").is_some() && position(rest, b"E0599").is_some()
            {
                return problem(out, "仅部分模组可用。 sophisticatedcore 与当前接口不兼容。 请改用适配版。 重启只会加载已就绪的模组。 失败记录： ",rest,"",t);
            }
            return problem(
                out,
                "仅部分模组可用。 重启只会加载已就绪的模组。 未编译通过的模组及原因： ",
                rest,
                "",
                t,
            );
        }
        // Stage::Chosen is also used after toggling mods, with no compile job.
        return literal("下次启动将应用当前选择。 这不代表所有模组都已编译。 请在模组页查看“未编译”标记。 若启动失败，下次将不加载该版本。");
    }
    if t.starts_with(b"A native mod runs with the game's full access:") {
        let github = position(t, b"Use GitHub compiles").is_some();
        if !github && position(t, b"the build server at ").is_some() {
            return literal("只编译你信任的模组。 原生模组拥有游戏的全部权限， 包括访问存档和已登录的账号。 代码将发送至上方的自定义服务器。 编译后需重启才能加载。");
        }
        return literal("请只编译可信模组。 原生模组拥有游戏的全部权限。 优先使用已编译的版本。 缺少时，模组文件会经 tailamods.cn 中转至官方编译服务， 失败时可能直连。 已发布的结果会缓存共享。 编译可能需要几分钟，重启后生效。 使用 GitHub 较慢，且日志公开。 若启动失败，下次将不加载该版本。");
    }
    if t.starts_with(b"Your native mods didn't open, so this start went without them ") {
        return problem(
            out,
            "原生模组加载失败，本次已停用。 请检查冲突并重新编译。 详情： ",
            t.get_unchecked(
                b"Your native mods didn't open, so this start went without them "
                    .len()
                    .min(n)..,
            ),
            "",
            t,
        );
    }
    if position(t, b"Native mods run with the game's full access.").is_some() {
        return if position(t, b"No builds for this version yet.").is_some() {
            literal("当前版本暂无可用构建。 原生模组拥有游戏的全部权限。 请只导入可信模组，并在模组页编译。")
        } else {
            literal("以下版本包含不同的原生模组。 原生模组拥有游戏的全部权限。 请只导入可信模组，并在模组页编译。")
        };
    }
    if t.starts_with(b"This build came from ") && t.ends_with(b", not from Starling's server.") {
        return join(
            out,
            "此版本来自第三方服务器： ".as_bytes(),
            t.get_unchecked(
                b"This build came from ".len()..n - b", not from Starling's server.".len(),
            ),
            " 。".as_bytes(),
            t,
        );
    }
    if t.starts_with(b"Compiling uses another build server: ") {
        return problem(
            out,
            "你正在使用第三方编译服务。 Starling 不对该服务负责。 ",
            t.get_unchecked(b"Compiling uses another build server: ".len()..),
            "",
            t,
        );
    }
    if let Some(i) = position(t, b" is not Starling's server.") {
        return join(out,t.get_unchecked(..i)," 是第三方服务器。 返回的程序拥有游戏的全部权限， 可访问存档和已登录的账号。 Starling 不对该服务负责。".as_bytes(),b"",t);
    }
    if position(t, b"sophisticatedcore").is_some()
        && position(t, b"E0599").is_some()
        && position(t, b"velocity").is_some()
    {
        if position(t, b"E0593").is_some() {
            return literal("sophisticatedcore 编译失败。 实体速度接口已变更（E0599）， 回调参数数量也不匹配（E0593）。 请安装适配版，或暂时停用此模组， 再编译其余模组。 切换服务器通常无法解决接口冲突。");
        }
        return literal("sophisticatedcore 编译失败。 背包与存储模组调用的速度接口 与当前游戏版本不兼容（E0599）。 请安装适配版，或暂时停用该模组， 再编译其余模组。");
    }
    if position(t, b"error[E").is_some() || position(t, b"could not compile").is_some() {
        let head = if position(t, b"E0593").is_some() {
            "编译失败，回调参数数量不符。 请检查模组与游戏版本是否匹配。 "
        } else if position(t, b"E0599").is_some() {
            "编译失败，找不到模组需要的接口。 请更新或停用不兼容的模组。 "
        } else {
            "模组编译失败，请检查版本和依赖。 "
        };
        return problem(out, head, t, "", t);
    }
    if t.starts_with(b"The mod store has no libraries for this Starling") {
        return literal("模组库暂未提供适配此版本和设备架构的文件。 请稍后重试。");
    }
    Text(p, n)
}

pub unsafe fn progress(t: &[u8], out: *mut u8) -> Option<Text> {
    for (prefix, suffix, pre, post) in [
        ("Compiling: ", "", "正在编译 · ", ""),
        ("Compile ", "?", "编译 ", "？"),
        ("Control textures: ", "", "正在准备触控贴图 ", ""),
        ("Sending ", " to GitHub...", "正在提交到 GitHub：", ""),
        (
            "Sending ",
            " to GitHub, together...",
            "正在合并提交到 GitHub：",
            "",
        ),
        ("In line: ", " before yours", "排队中，前方还有 ", " 个任务"),
        ("Downloading: ", " MB", "正在下载：", " MB"),
        ("Downloading ", "...", "正在下载 ", "…"),
        ("Play with ", "", "使用 ", " 启动"),
        ("", " (chosen)", "", "（已选择）"),
        ("", " is ready", "", " 已就绪，重启后生效"),
    ] {
        if t.len() > prefix.len() + suffix.len()
            && (prefix.is_empty()
                || position(t.get_unchecked(..prefix.len()), prefix.as_bytes()) == Some(0))
            && (suffix.is_empty()
                || position(t.get_unchecked(t.len() - suffix.len()..), suffix.as_bytes())
                    == Some(0))
        {
            return Some(join(
                out,
                pre.as_bytes(),
                t.get_unchecked(prefix.len()..t.len() - suffix.len()),
                post.as_bytes(),
                t,
            ));
        }
    }
    None
}
