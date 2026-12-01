import json
import urllib.request

BASE = "http://localhost:8090/blog/v1"
IMGS = [
    "http://localhost:8090/blog/v1/media/food/2026/11/8c4e14043b1e447ca8d492b777bfca74.jpg",
    "http://localhost:8090/blog/v1/media/food/2026/11/1d88631d50fe4e7987017d42cfa66ca5.jpg",
    "http://localhost:8090/blog/v1/media/food/2026/11/c303047274b24fd2aba3be74d8082294.jpg",
    "http://localhost:8090/blog/v1/media/food/2026/11/158d508d7530402fa01a8468d10efeff.jpg",
    "http://localhost:8090/blog/v1/media/food/2026/11/73913d7208034db7be896231b7cfb768.jpg",
]


def post(path, payload=None):
    data = json.dumps(payload or {}).encode()
    req = urllib.request.Request(BASE + path, data=data, method="POST",
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=20) as resp:
        body = json.loads(resp.read().decode())
    if body.get("code") != 0:
        raise RuntimeError(body)
    return body["data"]


def get(path):
    with urllib.request.urlopen(BASE + path, timeout=20) as resp:
        return json.loads(resp.read().decode())["data"]


def media(*idx):
    return [{"type": "image", "url": IMGS[i]} for i in idx]


spots = [
    dict(name="弄堂小馆", city="上海", address="黄浦区进贤路 128 号", lat=31.2304, lng=121.4737,
         category="家常菜", price=68, verdict="good", rating=5, m=media(0, 1),
         content="红烧肉炖得酥而不散，配一碗菜饭刚刚好。老板会记得你上次点了什么。"),
    dict(name="面香里", city="上海", address="徐汇区永康路 21 号", lat=31.2210, lng=121.4520,
         category="面馆", price=32, verdict="good", rating=4, m=media(2),
         content="葱油拌面是小时候的味道，面身偏硬一点，记得让师傅多煮十秒。"),
    dict(name="油爆虾大排档", city="上海", address="静安区昌平路 66 号", lat=31.2380, lng=121.4900,
         category="小吃", price=95, verdict="bad", rating=2, m=media(3),
         content="虾不新鲜，壳和肉粘在一起，等了四十分钟才上菜。不会再去了。"),
    dict(name="巷子口串串", city="成都", address="武侯区玉林横街 7 号", lat=30.6598, lng=104.0633,
         category="烧烤", price=55, verdict="good", rating=5, m=media(4, 0),
         content="牛油锅底香得很直接，签签按根算，两个人吃到扶墙才一百出头。"),
    dict(name="老妈蹄花", city="成都", address="青羊区宽窄巷子东口", lat=30.6720, lng=104.0580,
         category="家常菜", price=45, verdict="bad", rating=2, m=media(1),
         content="汤是温的，蹄花炖得不够烂，蘸水也偏咸。名气大于味道。"),
    dict(name="湖边咖啡", city="杭州", address="西湖区北山街 9 号", lat=30.2489, lng=120.1552,
         category="咖啡", price=38, verdict="good", rating=4, m=media(2, 3),
         content="坐在窗边能看到一整排梧桐，手冲偏果酸，配的司康是现烤的。"),
]

created = []
for item in spots:
    data = post("/food/checkins", {
        "spot": {
            "name": item["name"], "city": item["city"], "address": item["address"],
            "latitude": item["lat"], "longitude": item["lng"],
            "category": item["category"], "pricePerPerson": item["price"],
        },
        "verdict": item["verdict"], "rating": item["rating"],
        "content": item["content"], "media": item["m"], "visibility": "public",
    })
    created.append(data)
    print("created", data["id"], data["spot"]["name"], data["spot"]["id"])

# 一键种草 → 再打卡同一家店，验证「转正」
want = post("/me/food/wants", {"checkinId": created[0]["id"], "note": "想再去吃一次红烧肉"})
print("want", want["id"], want["spot"]["name"])

convert = post("/food/checkins", {
    "spot": {"id": created[0]["spot"]["id"]},
    "verdict": "good", "rating": 5,
    "content": "二刷。这次点了腌笃鲜，汤鲜得干净，还是那个味道。",
    "media": media(4), "visibility": "private",
})
print("converted fromWant =", convert.get("fromWant"))

for target in created[1:4]:
    post(f"/food/checkins/{target['id']}/like")

print("cities", json.dumps(get("/food/cities"), ensure_ascii=False))
print("spots", len(get("/food/spots")), "| 成都", len(get("/food/spots?city=%E6%88%90%E9%83%BD")))
print("album", get("/me/food/album")["total"])
print("feed 成都", get("/food/feed?city=%E6%88%90%E9%83%BD")["total"])
print("wants", len(get("/me/food/wants")))
