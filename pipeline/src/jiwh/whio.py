"""数仓交换层读写：路径一律相对数仓根目录 JI_WH（如 stg/stg_enrich_in）。

- JI_FS=hdfs（虚拟机默认）：经 `hdfs dfs` 读写 HDFS；
- JI_FS=local（Agent 侧 mini-Hive 验证）：JI_WH 是本地目录（与容器内 Hive 共享）。
Hive 写出的文件没有扩展名（000000_0），读目录时跳过以 `_` 或 `.` 开头的文件。
"""

from __future__ import annotations

import json
import os
import subprocess
import tempfile
from collections.abc import Iterable, Iterator
from pathlib import Path
from typing import Any


def _root() -> str:
    root = os.environ.get("JI_WH")
    if not root:
        raise SystemExit("缺少环境变量 JI_WH（数仓根目录），请先 source conf/jobinsight.env")
    return root.rstrip("/")


def _local() -> bool:
    return os.environ.get("JI_FS", "hdfs") == "local"


def _visible(name: str) -> bool:
    return not name.startswith(("_", "."))


def read_jsonl(rel_dir: str) -> Iterator[dict[str, Any]]:
    """逐行读取一个交换目录下的全部 JSON Lines 文件。"""
    base = f"{_root()}/{rel_dir.strip('/')}"
    if _local():
        files = sorted(p for p in Path(base).iterdir() if p.is_file() and _visible(p.name)) if Path(base).exists() else []
        for p in files:
            with p.open(encoding="utf-8") as f:
                yield from (json.loads(line) for line in f if line.strip())
        return
    listing = subprocess.run(["hdfs", "dfs", "-ls", "-C", base], capture_output=True, text=True)
    if listing.returncode != 0:
        return
    for path in sorted(listing.stdout.split()):
        if not _visible(path.rsplit("/", 1)[-1]):
            continue
        with subprocess.Popen(["hdfs", "dfs", "-cat", path], stdout=subprocess.PIPE, text=True, encoding="utf-8") as proc:
            assert proc.stdout is not None
            for line in proc.stdout:
                if line.strip():
                    yield json.loads(line)
        if proc.returncode:
            raise RuntimeError(f"hdfs dfs -cat 失败：{path}")


def write_jsonl(rel_file: str, rows: Iterable[dict[str, Any]]) -> int:
    """整体覆盖写一个交换文件；先写临时文件再上传/改名，避免下游读到半个文件。"""
    target = f"{_root()}/{rel_file.strip('/')}"
    n = 0
    tmp_dir = None
    if _local():
        Path(target).parent.mkdir(parents=True, exist_ok=True)
        tmp_dir = str(Path(target).parent)  # 同目录临时文件（前缀 . 让 Hive 忽略），保证改名是原子的
    with tempfile.NamedTemporaryFile("w", encoding="utf-8", prefix=".tmp-", suffix=".jsonl", dir=tmp_dir, delete=False) as tmp:
        for row in rows:
            tmp.write(json.dumps(row, ensure_ascii=False) + "\n")
            n += 1
    try:
        if _local():
            os.replace(tmp.name, target)
            os.chmod(target, 0o644)
        else:
            parent = target.rsplit("/", 1)[0]
            subprocess.run(["hdfs", "dfs", "-mkdir", "-p", parent], check=True)
            subprocess.run(["hdfs", "dfs", "-put", "-f", tmp.name, target], check=True)
    finally:
        if os.path.exists(tmp.name):
            os.unlink(tmp.name)
    return n


def list_dirs(rel_dir: str) -> list[str]:
    """列出一个目录下的子目录名（如分区目录 dt=2026-12-14），按名称排序；目录不存在时返回空列表。"""
    base = f"{_root()}/{rel_dir.strip('/')}"
    if _local():
        p = Path(base)
        return sorted(c.name for c in p.iterdir() if c.is_dir() and _visible(c.name)) if p.exists() else []
    listing = subprocess.run(["hdfs", "dfs", "-ls", base], capture_output=True, text=True)
    if listing.returncode != 0:
        if "No such file" in listing.stderr:
            return []
        raise RuntimeError(f"hdfs dfs -ls 失败：{base}：{listing.stderr.strip()}")
    names = []
    for line in listing.stdout.splitlines():
        parts = line.split()
        if len(parts) >= 8 and parts[0].startswith("d"):
            name = parts[-1].rstrip("/").rsplit("/", 1)[-1]
            if _visible(name):
                names.append(name)
    return sorted(names)
