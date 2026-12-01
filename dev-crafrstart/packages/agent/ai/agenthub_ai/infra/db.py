"""MySQL 访问：与 Java 控制面共用库（docs/05 §13.0 读写边界）。

记忆与评测的读写量低，采用「每次操作一个短连接 + 线程执行」，
避免引入连接池与事件循环绑定的复杂度。
"""

from __future__ import annotations

import asyncio
import logging
from functools import lru_cache
from typing import Any, Sequence

import pymysql
from pymysql.cursors import DictCursor

from agenthub_ai.settings import DatabaseSettings, get_settings

logger = logging.getLogger(__name__)


class DatabaseUnavailable(Exception):
    """数据库不可用，由调用方映射为业务错误码。"""


class MySqlDatabase:
    """最小可用的 MySQL 客户端；SQL 全部参数化，禁止拼接用户输入。"""

    def __init__(self, cfg: DatabaseSettings) -> None:
        self._cfg = cfg

    @property
    def enabled(self) -> bool:
        return self._cfg.enabled

    def _connect(self) -> pymysql.connections.Connection:
        cfg = self._cfg
        return pymysql.connect(
            host=cfg.host,
            port=cfg.port,
            user=cfg.user,
            password=cfg.password,
            database=cfg.name,
            charset=cfg.charset,
            cursorclass=DictCursor,
            autocommit=True,
            connect_timeout=int(cfg.connect_timeout_s),
            read_timeout=int(cfg.read_timeout_s),
            write_timeout=int(cfg.write_timeout_s),
        )

    def _query_sync(self, sql: str, params: Sequence[Any]) -> list[dict[str, Any]]:
        with self._connect() as conn, conn.cursor() as cursor:
            cursor.execute(sql, tuple(params))
            return list(cursor.fetchall())

    def _execute_sync(self, sql: str, params: Sequence[Any]) -> int:
        with self._connect() as conn, conn.cursor() as cursor:
            cursor.execute(sql, tuple(params))
            return cursor.rowcount

    def _execute_many_sync(self, sql: str, rows: Sequence[Sequence[Any]]) -> int:
        if not rows:
            return 0
        with self._connect() as conn, conn.cursor() as cursor:
            cursor.executemany(sql, [tuple(row) for row in rows])
            return cursor.rowcount

    async def query(self, sql: str, params: Sequence[Any] = ()) -> list[dict[str, Any]]:
        if not self._cfg.enabled:
            raise DatabaseUnavailable("数据库访问未启用")
        try:
            return await asyncio.to_thread(self._query_sync, sql, params)
        except pymysql.MySQLError as exc:
            logger.warning("db_query_failed: %s", exc, extra={"event": "db_query_failed"})
            raise DatabaseUnavailable(str(exc)) from exc

    async def execute(self, sql: str, params: Sequence[Any] = ()) -> int:
        if not self._cfg.enabled:
            raise DatabaseUnavailable("数据库访问未启用")
        try:
            return await asyncio.to_thread(self._execute_sync, sql, params)
        except pymysql.MySQLError as exc:
            logger.warning("db_execute_failed: %s", exc, extra={"event": "db_execute_failed"})
            raise DatabaseUnavailable(str(exc)) from exc

    async def execute_many(self, sql: str, rows: Sequence[Sequence[Any]]) -> int:
        if not self._cfg.enabled:
            raise DatabaseUnavailable("数据库访问未启用")
        try:
            return await asyncio.to_thread(self._execute_many_sync, sql, rows)
        except pymysql.MySQLError as exc:
            logger.warning("db_execute_failed: %s", exc, extra={"event": "db_execute_failed"})
            raise DatabaseUnavailable(str(exc)) from exc


@lru_cache(maxsize=1)
def get_database() -> MySqlDatabase:
    return MySqlDatabase(get_settings().database)


def reset_database() -> None:
    """测试与配置热更新时清理单例。"""

    get_database.cache_clear()
