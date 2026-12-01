import pymysql

conn = pymysql.connect(
    host="127.0.0.1", port=13306, user="root", password="123456",
    database="agenthub", charset="utf8mb4",
)
cur = conn.cursor(pymysql.cursors.DictCursor)
cur.execute(
    "SELECT chunk_id, doc_id, level, content FROM chunk_meta "
    "WHERE enabled = 1 AND kb_id = '01M62MBA7XFKH9JHS04S47SGK1' ORDER BY level, chunk_id"
)
for row in cur.fetchall():
    print(row["chunk_id"], row["level"], row["doc_id"], (row["content"] or "")[:120].replace("\n", " "))
conn.close()
