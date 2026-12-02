#!/usr/bin/env python
"""把一次 Alpha 构建发布到 `wrongbook-alpha` 仓库（只有 Release、不含源码）。

为什么要这个脚本：跨仓库发布需要一个对 `wrongbook-alpha` 有 contents:write 的 PAT，
而 GitHub Actions 里默认的 GITHUB_TOKEN 只能操作本仓库；仓库 Secret 没配好时，
`alpha.yml` 现在只会构建 + 上传 artifact，不会自动发布。这时用本脚本手动发。

用法（token 只放环境变量，别写进命令行历史）：

    $env:GITHUB_TOKEN = "github_pat_xxx"
    python scripts/publish-alpha.py 0.14.A01

默认取 `docs/release-notes/v<版本>.md` 作为正文、`dist/wrongbook-v<版本>.apk` 作为资产；
已存在同版本 release 时复用（不重复建），同名资产会被替换。
"""
import io
import json
import os
import sys
import urllib.error
import urllib.request

OWNER = "chenzhizixin2010"
REPO = "wrongbook-alpha"
API = "https://api.github.com"


def headers(token):
    return {
        "Authorization": f"Bearer {token}",
        "Accept": "application/vnd.github+json",
        "User-Agent": "Errata-Publish",
        "X-GitHub-Api-Version": "2022-11-28",
    }


def call(method, url, token, payload=None, raw=None, ctype="application/json"):
    data = raw if raw is not None else (json.dumps(payload).encode() if payload is not None else None)
    h = headers(token)
    if data is not None:
        h["Content-Type"] = ctype
    req = urllib.request.Request(url, data=data, headers=h, method=method)
    try:
        with urllib.request.urlopen(req, timeout=1800) as r:
            body = r.read().decode()
            return r.status, (json.loads(body) if body.strip().startswith(("{", "[")) else body)
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode()[:400]


def main():
    if len(sys.argv) < 2:
        print("用法: python scripts/publish-alpha.py <版本号，如 0.14.A01> [apk路径]")
        return 2
    version = sys.argv[1].lstrip("v")
    tag = f"v{version}"
    token = os.environ.get("GITHUB_TOKEN", "").strip()
    if not token:
        print("缺少环境变量 GITHUB_TOKEN")
        return 2

    apk = sys.argv[2] if len(sys.argv) > 2 else os.path.join("dist", f"wrongbook-{tag}.apk")
    if not os.path.isfile(apk):
        print(f"找不到 APK: {apk}")
        return 2
    notes_path = os.path.join("docs", "release-notes", f"{tag}.md")
    body = io.open(notes_path, encoding="utf-8").read() if os.path.isfile(notes_path) else ""

    # 1) 已有同版本 release 就复用
    s, rels = call("GET", f"{API}/repos/{OWNER}/{REPO}/releases", token)
    if s != 200:
        print("列 release 失败:", s, rels)
        return 1
    rel = next((r for r in rels if r.get("tag_name") == tag), None)
    if rel:
        print(f"复用已有 release {tag} (id={rel['id']})")
        s, _ = call("PATCH", f"{API}/repos/{OWNER}/{REPO}/releases/{rel['id']}", token, {"body": body})
        print("  更新正文 ->", s)
    else:
        s, rel = call("POST", f"{API}/repos/{OWNER}/{REPO}/releases", token, {
            "tag_name": tag,
            "target_commitish": "main",
            "name": f"Alpha {tag}",
            "body": body,
            "prerelease": True,
            "draft": False,
        })
        print("建 release ->", s, rel.get("html_url") if isinstance(rel, dict) else rel)
        if not isinstance(rel, dict) or "id" not in rel:
            return 1

    # 2) 同名资产先删再传（GitHub 不允许同 release 下重名）
    s, assets = call("GET", f"{API}/repos/{OWNER}/{REPO}/releases/{rel['id']}/assets", token)
    if s == 200:
        for a in assets:
            if a["name"] == os.path.basename(apk):
                s2, _ = call("DELETE", f"{API}/repos/{OWNER}/{REPO}/releases/assets/{a['id']}", token)
                print(f"  删除同名资产 {a['name']} -> {s2}")

    with io.open(apk, "rb") as f:
        data = f.read()
    print(f"上传 {os.path.basename(apk)}  {len(data)/1024/1024:.1f} MB …")
    s, asset = call(
        "POST",
        f"https://uploads.github.com/repos/{OWNER}/{REPO}/releases/{rel['id']}/assets"
        f"?name={os.path.basename(apk)}",
        token, raw=data, ctype="application/vnd.android.package-archive")
    print("asset ->", s, f"{asset.get('size',0)/1024/1024:.1f} MB" if isinstance(asset, dict) else asset)
    print("完成:", rel["html_url"])
    return 0


if __name__ == "__main__":
    sys.exit(main())
