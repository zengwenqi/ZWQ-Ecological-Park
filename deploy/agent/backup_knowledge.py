#!/usr/bin/env python3
"""知识库本地备份：一键导出 MySQL chunk_meta、Qdrant collection 快照与 BM25 索引目录。

默认值取自 agenthub_ai/config/application.yaml，并支持环境变量覆盖：
  DB_HOST / DB_PORT / DB_USER / DB_PASSWORD / DB_NAME
  QDRANT_URL / QDRANT_API_KEY / BM25_ROOT

用法示例：
  python deploy/backup_knowledge.py
  python deploy/backup_knowledge.py --kb-id 01M6QDMJHJA8R3FEQ2MG0RAHHR
  python deploy/backup_knowledge.py --out D:\\backup\\kb --zip
  python deploy/backup_knowledge.py --skip-qdrant --skip-bm25
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import shutil
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any

PROJECT_ROOT = Path(__file__).resolve().parents[2]
AI_ROOT = PROJECT_ROOT / "projects" / "agent" / "ai"
DEFAULT_CONFIG = AI_ROOT / "config" / "application.yaml"
TABLE = "chunk_meta"
INSERT_BATCH = 200
PROGRESS_EVERY = 2000


def log(message: str) -> None:
    print(message, flush=True)


def load_yaml(path: Path) -> dict[str, Any]:
    if not path.exists():
        return {}
    import yaml

    with path.open("r", encoding="utf-8") as handle:
        return yaml.safe_load(handle) or {}


def load_dotenv(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    if not path.exists():
        return values
    for line in path.read_text(encoding="utf-8").splitlines():
        text = line.strip()
        if not text or text.startswith("#") or "=" not in text:
            continue
        key, value = text.split("=", 1)
        values[key.strip()] = value.strip().strip('"').strip("'")
    return values


def resolve_path(value: str, base: Path) -> Path:
    path = Path(value).expanduser()
    return path if path.is_absolute() else (base / path).resolve()


def _sql_literal(value: Any, escape_string) -> str:
    if value is None:
        return "NULL"
    if isinstance(value, bool):
        return "1" if value else "0"
    if isinstance(value, (int, float)):
        return str(value)
    if isinstance(value, dt.datetime):
        return "'" + value.isoformat(sep=" ") + "'"
    if isinstance(value, (dt.date, dt.time)):
        return "'" + value.isoformat() + "'"
    if isinstance(value, bytes):
        return "X'" + value.hex() + "'"
    return "'" + escape_string(str(value)) + "'"


def dump_chunk_meta(
    out_dir: Path,
    kb_id: str | None,
    host: str,
    port: int,
    user: str,
    password: str,
    database: str,
) -> dict[str, Any]:
    """导出 chunk_meta 为可直接执行的 SQL（建表 + 分批 INSERT）。"""

    import pymysql
    from pymysql.converters import escape_string

    target = out_dir / f"{TABLE}.sql"
    connection = pymysql.connect(
        host=host,
        port=port,
        user=user,
        password=password,
        database=database,
        charset="utf8mb4",
        cursorclass=pymysql.cursors.SSCursor,
        autocommit=False,
    )
    rows = 0
    try:
        # 建表语句用缓冲游标读取，避免流式游标残留未读完的结果集
        with connection.cursor(pymysql.cursors.Cursor) as meta_cursor:
            meta_cursor.execute("SET SESSION TRANSACTION ISOLATION LEVEL REPEATABLE READ")
            meta_cursor.execute("START TRANSACTION READ ONLY")
            meta_cursor.execute(f"SHOW CREATE TABLE `{TABLE}`")
            create_row = meta_cursor.fetchone()
        if not create_row:
            raise RuntimeError(f"表 {TABLE} 不存在")
        create_sql = create_row[1].replace(
            f"CREATE TABLE `{TABLE}`", f"CREATE TABLE IF NOT EXISTS `{TABLE}`", 1
        )

        with connection.cursor(pymysql.cursors.SSCursor) as cursor:
            where = ""
            params: tuple[Any, ...] = ()
            if kb_id:
                where = " WHERE kb_id = %s"
                params = (kb_id,)
            cursor.execute(
                f"SELECT * FROM `{TABLE}`{where} "
                "ORDER BY kb_id, doc_id, index_version, level, seq",
                params,
            )
            columns = [item[0] for item in cursor.description]
            column_sql = ", ".join(f"`{name}`" for name in columns)
            header = (
                f"-- AgengtProject 知识库切片备份\n"
                f"-- 生成时间: {dt.datetime.now().isoformat(timespec='seconds')}\n"
                f"-- 来源库: {database}.{TABLE}"
                + (f"（仅 {kb_id}）\n" if kb_id else "（全量）\n")
                + "\n"
            )

            with target.open("w", encoding="utf-8", newline="\n") as handle:
                handle.write(header)
                handle.write("-- 建表语句\n")
                handle.write(create_sql.rstrip(";") + ";\n\n")
                handle.write("-- 数据\n")
                batch: list[tuple[Any, ...]] = []

                def flush(items: list[tuple[Any, ...]]) -> None:
                    if not items:
                        return
                    values = ",\n".join(
                        "(" + ", ".join(_sql_literal(value, escape_string) for value in row) + ")"
                        for row in items
                    )
                    handle.write(f"INSERT INTO `{TABLE}` ({column_sql}) VALUES\n{values};\n")

                for row in cursor:
                    batch.append(row)
                    rows += 1
                    if len(batch) >= INSERT_BATCH:
                        flush(batch)
                        batch.clear()
                    if rows % PROGRESS_EVERY == 0:
                        log(f"  MySQL chunk_meta 已导出 {rows} 行…")
                flush(batch)

        log(f"  MySQL chunk_meta 完成：{rows} 行 -> {target}")
        return {"status": "ok", "file": str(target.name), "rows": rows}
    finally:
        connection.rollback()
        connection.close()


class QdrantClient:
    def __init__(self, base_url: str, api_key: str = "", timeout: int = 600) -> None:
        self.base_url = base_url.rstrip("/")
        self.api_key = api_key
        self.timeout = timeout

    def _request(self, method: str, path: str) -> urllib.response.addinfourl:
        url = self.base_url + path
        request = urllib.request.Request(url, method=method)
        if self.api_key:
            request.add_header("api-key", self.api_key)
        try:
            return urllib.request.urlopen(request, timeout=self.timeout)
        except urllib.error.HTTPError as exc:
            detail = exc.read().decode("utf-8", "replace")[:300]
            raise RuntimeError(f"Qdrant {method} {path} 失败: HTTP {exc.code} {detail}") from exc
        except urllib.error.URLError as exc:
            raise RuntimeError(f"无法连接 Qdrant {self.base_url}: {exc.reason}") from exc

    def list_collections(self) -> list[str]:
        with self._request("GET", "/collections") as response:
            payload = json.loads(response.read().decode("utf-8"))
        return [item["name"] for item in payload.get("result", {}).get("collections", [])]

    def create_snapshot(self, collection: str) -> str:
        path = f"/collections/{urllib.parse.quote(collection, safe='')}/snapshots"
        with self._request("POST", path) as response:
            payload = json.loads(response.read().decode("utf-8"))
        name = payload.get("result", {}).get("name")
        if not name:
            raise RuntimeError(f"Qdrant 未返回快照名称: {payload}")
        return name

    def download_snapshot(self, collection: str, snapshot: str, target: Path) -> int:
        path = (
            f"/collections/{urllib.parse.quote(collection, safe='')}"
            f"/snapshots/{urllib.parse.quote(snapshot, safe='')}"
        )
        target.parent.mkdir(parents=True, exist_ok=True)
        written = 0
        with self._request("GET", path) as response, target.open("wb") as handle:
            while True:
                chunk = response.read(1024 * 1024)
                if not chunk:
                    break
                handle.write(chunk)
                written += len(chunk)
        return written

    def delete_snapshot(self, collection: str, snapshot: str) -> None:
        path = (
            f"/collections/{urllib.parse.quote(collection, safe='')}"
            f"/snapshots/{urllib.parse.quote(snapshot, safe='')}"
        )
        with self._request("DELETE", path):
            pass


def export_qdrant(
    out_dir: Path,
    qdrant_url: str,
    qdrant_key: str,
    kb_id: str | None,
    keep_remote: bool,
) -> dict[str, Any]:
    client = QdrantClient(qdrant_url, qdrant_key)
    collections = client.list_collections()
    if kb_id:
        pattern = re.compile(rf"^kb_{re.escape(kb_id)}_v\d+$")
        collections = [name for name in collections if pattern.match(name)]
    if not collections:
        reason = f"没有匹配的知识库 collection（kb_id={kb_id}）" if kb_id else "Qdrant 中没有任何 collection"
        log(f"  Qdrant 跳过：{reason}")
        return {"status": "skipped", "reason": reason, "collections": []}

    exported: list[dict[str, Any]] = []
    for collection in collections:
        log(f"  创建快照 {collection} …")
        snapshot = client.create_snapshot(collection)
        target = out_dir / "qdrant" / collection / snapshot
        size = client.download_snapshot(collection, snapshot, target)
        log(f"  下载完成 {collection}/{snapshot}（{size / 1024 / 1024:.1f} MB）")
        if not keep_remote:
            try:
                client.delete_snapshot(collection, snapshot)
            except RuntimeError as exc:
                log(f"  警告：远端快照未删除，可稍后手动清理：{exc}")
        exported.append(
            {"collection": collection, "snapshot": snapshot, "bytes": size, "file": str(target.relative_to(out_dir))}
        )
    return {"status": "ok", "collections": exported}


def export_bm25(out_dir: Path, bm25_root: Path, kb_id: str | None) -> dict[str, Any]:
    source = bm25_root / kb_id if kb_id else bm25_root
    if not source.exists():
        reason = f"BM25 目录不存在: {source}"
        log(f"  BM25 跳过：{reason}")
        return {"status": "skipped", "reason": reason}
    target = out_dir / "bm25" / (kb_id if kb_id else "")
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copytree(source, target, dirs_exist_ok=True)
    files = 0
    total = 0
    for item in target.rglob("*"):
        if item.is_file():
            files += 1
            total += item.stat().st_size
    log(f"  BM25 完成：{files} 个文件，{total / 1024 / 1024:.1f} MB -> {target}")
    return {
        "status": "ok",
        "source": str(source),
        "files": files,
        "bytes": total,
        "dir": str(target.relative_to(out_dir)),
    }


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="导出知识库切片、向量与 BM25 索引，便于本地备份")
    parser.add_argument("--kb-id", help="只备份指定知识库；缺省备份全部")
    parser.add_argument("--out", help="输出目录；缺省为 backup/kb-backup-时间戳")
    parser.add_argument("--config", default=str(DEFAULT_CONFIG), help="智能面配置文件路径")
    parser.add_argument("--mysql-host")
    parser.add_argument("--mysql-port", type=int)
    parser.add_argument("--mysql-user")
    parser.add_argument("--mysql-password")
    parser.add_argument("--mysql-database")
    parser.add_argument("--qdrant-url")
    parser.add_argument("--qdrant-api-key")
    parser.add_argument("--bm25-root")
    parser.add_argument("--keep-remote-snapshot", action="store_true", help="保留 Qdrant 服务端快照")
    parser.add_argument("--skip-mysql", action="store_true")
    parser.add_argument("--skip-qdrant", action="store_true")
    parser.add_argument("--skip-bm25", action="store_true")
    parser.add_argument("--zip", action="store_true", help="完成后打包为同名 zip")
    return parser


def main() -> int:
    args = build_parser().parse_args()
    config_path = Path(args.config).resolve()
    config = load_yaml(config_path)
    dotenv = load_dotenv(AI_ROOT / ".env")

    def pick(cli_value: Any, env_key: str, config_value: Any, default: Any = None) -> Any:
        if cli_value is not None:
            return cli_value
        if env_key and (os.environ.get(env_key) or dotenv.get(env_key)):
            return os.environ.get(env_key) or dotenv.get(env_key)
        return default if config_value is None else config_value

    database_cfg = config.get("database") or {}
    qdrant_cfg = config.get("qdrant") or {}
    retrieval_cfg = config.get("retrieval") or {}

    mysql_host = str(pick(args.mysql_host, "DB_HOST", database_cfg.get("host"), "127.0.0.1"))
    mysql_port = int(pick(args.mysql_port, "DB_PORT", database_cfg.get("port"), 3306))
    mysql_user = str(pick(args.mysql_user, "DB_USER", database_cfg.get("user"), "root"))
    mysql_password = str(pick(args.mysql_password, "DB_PASSWORD", database_cfg.get("password"), ""))
    mysql_database = str(pick(args.mysql_database, "DB_NAME", database_cfg.get("name"), "agenthub"))
    qdrant_url = str(pick(args.qdrant_url, "QDRANT_URL", qdrant_cfg.get("url"), "http://127.0.0.1:6333"))
    qdrant_key = str(pick(args.qdrant_api_key, "QDRANT_API_KEY", qdrant_cfg.get("api_key"), ""))
    bm25_root = resolve_path(
        str(pick(args.bm25_root, "BM25_ROOT", retrieval_cfg.get("bm25_root"), "data/bm25")),
        AI_ROOT,
    )

    stamp = dt.datetime.now().strftime("%Y%m%d-%H%M%S")
    if args.out:
        out_dir = Path(args.out).expanduser().resolve()
        if out_dir.exists() and any(out_dir.iterdir()):
            out_dir = out_dir.parent / f"{out_dir.name}-{stamp}"
    else:
        out_dir = PROJECT_ROOT / "backup" / f"kb-backup-{stamp}"
    out_dir.mkdir(parents=True, exist_ok=True)

    log("=" * 64)
    log(f"知识库备份开始：{stamp}")
    log(f"  输出目录：{out_dir}")
    log(f"  知识库过滤：{args.kb_id or '全部'}")
    log(f"  MySQL：{mysql_user}@{mysql_host}:{mysql_port}/{mysql_database}")
    log(f"  Qdrant：{qdrant_url}")
    log(f"  BM25：{bm25_root}")
    log("=" * 64)

    result: dict[str, Any] = {
        "createdAt": dt.datetime.now().isoformat(timespec="seconds"),
        "kbId": args.kb_id,
        "sources": {
            "mysql": f"{mysql_host}:{mysql_port}/{mysql_database}",
            "qdrant": qdrant_url,
            "bm25": str(bm25_root),
        },
        "mysql": None,
        "qdrant": None,
        "bm25": None,
    }
    errors: list[str] = []

    if not args.skip_mysql:
        log("1/3 导出 MySQL chunk_meta …")
        try:
            result["mysql"] = dump_chunk_meta(
                out_dir, args.kb_id, mysql_host, mysql_port, mysql_user, mysql_password, mysql_database
            )
        except Exception as exc:  # noqa: BLE001 - 单段失败不影响其他备份
            message = f"MySQL 导出失败: {exc}"
            log(f"  {message}")
            errors.append(message)
            result["mysql"] = {"status": "failed", "error": str(exc)}

    if not args.skip_qdrant:
        log("2/3 导出 Qdrant collection 快照 …")
        try:
            result["qdrant"] = export_qdrant(
                out_dir, qdrant_url, qdrant_key, args.kb_id, args.keep_remote_snapshot
            )
        except Exception as exc:  # noqa: BLE001
            message = f"Qdrant 导出失败: {exc}"
            log(f"  {message}")
            errors.append(message)
            result["qdrant"] = {"status": "failed", "error": str(exc)}

    if not args.skip_bm25:
        log("3/3 复制 BM25 索引目录 …")
        try:
            result["bm25"] = export_bm25(out_dir, bm25_root, args.kb_id)
        except Exception as exc:  # noqa: BLE001
            message = f"BM25 复制失败: {exc}"
            log(f"  {message}")
            errors.append(message)
            result["bm25"] = {"status": "failed", "error": str(exc)}

    result["errors"] = errors
    result["notes"] = [
        "恢复顺序：先执行 chunk_meta.sql，再恢复 Qdrant 快照，最后覆盖 BM25 目录。",
        "Qdrant 快照恢复到其他实例后，需要把别名 kb_{kbId}_active 指向恢复出的 collection。",
        "BM25 目录必须与 MySQL 中的 index_version 对应，否则检索会读到旧版本切片。",
    ]
    manifest = out_dir / "manifest.json"
    manifest.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")

    if args.zip:
        archive = shutil.make_archive(str(out_dir), "zip", root_dir=out_dir)
        log(f"已打包：{archive}")

    log("=" * 64)
    if errors:
        log(f"备份完成，但有 {len(errors)} 个失败项：")
        for item in errors:
            log(f"  - {item}")
        log(f"清单：{manifest}")
        return 1
    log(f"备份完成：{out_dir}")
    log(f"清单：{manifest}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
