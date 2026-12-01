"""身份中心前端配套接口的端到端验证：注册 → 登录 → 授权 → 发码 → 换令牌 → 静默授权 → 账号中心。"""

import base64
import hashlib
import http.cookiejar
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

SSO = "http://localhost:8070"
BLOG_REDIRECT = "http://localhost:8090/blog/v1/auth/oidc/callback"
BLOG_SECRET = "sso-blog-dev-secret"

PASS = []
FAIL = []


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def new_client():
    jar = http.cookiejar.CookieJar()
    opener = urllib.request.build_opener(
        urllib.request.HTTPCookieProcessor(jar), NoRedirect()
    )
    return opener


def call(opener, method, url, data=None, headers=None, follow=False):
    body = None
    hdrs = dict(headers or {})
    if data is not None:
        if isinstance(data, dict):
            body = urllib.parse.urlencode(data).encode()
            hdrs.setdefault("Content-Type", "application/x-www-form-urlencoded")
        elif isinstance(data, str):
            body = data.encode()
            hdrs.setdefault("Content-Type", "application/json")
        else:
            body = data
    req = urllib.request.Request(url, data=body, headers=hdrs, method=method)
    try:
        resp = opener.open(req, timeout=10)
        return resp.status, dict(resp.headers), resp.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as exc:
        text = exc.read().decode("utf-8", "replace")
        if follow and exc.code in (301, 302, 303, 307, 308):
            location = exc.headers.get("Location")
            if location:
                return call(opener, "GET", urllib.parse.urljoin(url, location), follow=follow)
        return exc.code, dict(exc.headers or {}), text


def json_body(text):
    try:
        return json.loads(text)
    except Exception:
        return {}


def check(name, ok, detail=""):
    (PASS if ok else FAIL).append(name)
    print(("PASS " if ok else "FAIL ") + name + ((" :: " + str(detail)) if detail and not ok else ""))


def b64url(raw):
    return base64.urlsafe_b64encode(raw).decode().rstrip("=")


def pkce():
    verifier = b64url(os.urandom(40))
    challenge = b64url(hashlib.sha256(verifier.encode()).digest())
    return verifier, challenge


def authorize_url(client_id, redirect_uri, challenge, state, scope="openid profile email"):
    query = urllib.parse.urlencode(
        {
            "client_id": client_id,
            "redirect_uri": redirect_uri,
            "response_type": "code",
            "scope": scope,
            "state": state,
            "code_challenge": challenge,
            "code_challenge_method": "S256",
        }
    )
    return f"{SSO}/oidc/authorize?{query}"


def request_id_from(location):
    parsed = urllib.parse.urlparse(location)
    return urllib.parse.parse_qs(parsed.query).get("request_id", [""])[0]


def main():
    stamp = int(time.time())
    username = f"tester{stamp % 100000}"
    email = f"{username}@example.com"
    opener = new_client()

    # 1. 首页与静态资源
    status, _, html = call(opener, "GET", SSO + "/")
    check("首页返回 SPA", status == 200 and "AgentHub" in html, status)

    status, _, html = call(opener, "GET", SSO + "/authorize?request_id=x")
    check("前端授权路由可刷新", status == 200 and "<div id=\"app\">" in html, status)

    # 2. 未登录发起授权 → 落到前端确认页
    verifier, challenge = pkce()
    status, headers, _ = call(opener, "GET", authorize_url("agenthub-blog", BLOG_REDIRECT, challenge, "st-1"))
    location = headers.get("Location", "")
    check("未登录授权跳前端", status == 302 and location.startswith(SSO + "/authorize?request_id="), location)
    rid = request_id_from(location)

    status, _, text = call(opener, "GET", f"{SSO}/api/oidc/pending?request_id={rid}")
    pending = json_body(text)
    check("pending 返回接入方", status == 200 and pending.get("client", {}).get("name") == "小站博客", text[:200])
    check("pending 显示未登录", pending.get("loggedIn") is False)
    check("pending 授权范围三项", len(pending.get("scopes", [])) == 3, pending.get("scopes"))

    # 3. 注册：验证码 + 创建账号
    status, _, text = call(opener, "POST", SSO + "/api/auth/register/code",
                           data=json.dumps({"email": email}), headers={"Content-Type": "application/json"})
    issued = json_body(text)
    code = issued.get("devCode", "")
    check("发送验证码（本地回显）", status == 200 and len(code) == 6, text[:200])

    payload = {"username": username, "email": email, "nickname": "测试食客",
               "password": "Passw0rd!2026", "code": code}
    status, _, text = call(opener, "POST", SSO + "/api/auth/register",
                           data=json.dumps(payload), headers={"Content-Type": "application/json"})
    registered = json_body(text)
    check("注册成功并自动登录", status == 200 and registered.get("loggedIn") is True, text[:200])

    status, _, text = call(opener, "GET", SSO + "/api/auth/session")
    session = json_body(text)
    check("会话已建立", session.get("loggedIn") is True and session.get("user", {}).get("username") == username,
          text[:200])

    # 4. 注册校验：重复账号、弱密码
    status, _, text = call(opener, "POST", SSO + "/api/auth/register",
                           data=json.dumps({**payload, "email": f"x{email}", "code": "000000"}),
                           headers={"Content-Type": "application/json"})
    check("重复账号被拒绝", status == 409, text[:200])

    status, _, text = call(opener, "POST", SSO + "/api/auth/register/code",
                           data=json.dumps({"email": f"weak{email}"}),
                           headers={"Content-Type": "application/json"})
    weak_code = json_body(text).get("devCode", "")
    status, _, text = call(opener, "POST", SSO + "/api/auth/register",
                           data=json.dumps({"username": f"w{stamp % 100000}", "email": f"weak{email}",
                                            "password": "12345678", "code": weak_code}),
                           headers={"Content-Type": "application/json"})
    check("弱密码被拒绝", status == 400, text[:200])

    # 5. 已登录但未授权 → 前端确认页；确认后发码
    verifier2, challenge2 = pkce()
    status, headers, _ = call(opener, "GET", authorize_url("agenthub-blog", BLOG_REDIRECT, challenge2, "st-2"))
    location = headers.get("Location", "")
    check("首次授权需要确认", status == 302 and location.startswith(SSO + "/authorize?request_id="), location)
    rid2 = request_id_from(location)

    status, _, text = call(opener, "GET", f"{SSO}/api/oidc/pending?request_id={rid2}")
    pending2 = json_body(text)
    check("确认页识别已登录", pending2.get("loggedIn") is True and pending2.get("granted") is False, text[:200])
    check("确认页带用户信息", pending2.get("user", {}).get("username") == username)

    status, _, text = call(opener, "POST", SSO + "/api/oidc/approve",
                           data=json.dumps({"requestId": rid2}), headers={"Content-Type": "application/json"})
    approved = json_body(text)
    redirect = approved.get("redirect", "")
    check("确认后回跳接入方", status == 200 and redirect.startswith(BLOG_REDIRECT), text[:200])
    params = urllib.parse.parse_qs(urllib.parse.urlparse(redirect).query)
    auth_code = params.get("code", [""])[0]
    check("回跳带 state", params.get("state", [""])[0] == "st-2", params)

    # 6. 换令牌
    status, _, text = call(opener, "POST", SSO + "/oidc/token", data={
        "grant_type": "authorization_code", "code": auth_code, "redirect_uri": BLOG_REDIRECT,
        "client_id": "agenthub-blog", "client_secret": BLOG_SECRET, "code_verifier": verifier2})
    tokens = json_body(text)
    check("授权码换令牌", status == 200 and tokens.get("access_token") and tokens.get("id_token"), text[:200])
    if tokens.get("id_token"):
        payload_part = tokens["id_token"].split(".")[1]
        payload_part += "=" * (-len(payload_part) % 4)
        claims = json.loads(base64.urlsafe_b64decode(payload_part))
        audience = claims.get("aud")
        audience = audience if isinstance(audience, list) else [audience]
        check("id_token 受众与主体正确", "agenthub-blog" in audience and claims.get("preferred_username") == username,
              claims)

    # 7. 已授权 → 静默发码（不再经过前端）
    verifier3, challenge3 = pkce()
    status, headers, _ = call(opener, "GET", authorize_url("agenthub-blog", BLOG_REDIRECT, challenge3, "st-3"))
    location = headers.get("Location", "")
    check("已授权静默发码", status == 302 and location.startswith(BLOG_REDIRECT) and "code=" in location, location)

    # 8. 拒绝授权
    verifier4, challenge4 = pkce()
    portal_redirect = "http://localhost:8100/portal/v1/auth/oidc/callback"
    status, headers, _ = call(opener, "GET", authorize_url("agenthub-portal", portal_redirect, challenge4, "st-4"))
    rid4 = request_id_from(headers.get("Location", ""))
    status, _, text = call(opener, "POST", SSO + "/api/oidc/deny",
                           data=json.dumps({"requestId": rid4}), headers={"Content-Type": "application/json"})
    denied = json_body(text)
    check("拒绝后回 access_denied", status == 200 and "error=access_denied" in denied.get("redirect", ""), text[:200])

    # 9. 账号中心
    status, _, text = call(opener, "GET", SSO + "/api/account")
    account = json_body(text)
    check("账号概览", status == 200 and account.get("stats", {}).get("apps") == 1, text[:200])

    status, _, text = call(opener, "PATCH", SSO + "/api/account/profile",
                           data=json.dumps({"nickname": "改过的昵称"}), headers={"Content-Type": "application/json"})
    check("修改昵称", status == 200 and json_body(text).get("user", {}).get("nickname") == "改过的昵称", text[:200])

    status, _, text = call(opener, "GET", SSO + "/api/account/grants")
    grants = json_body(text).get("items", [])
    check("授权列表含博客", status == 200 and any(g.get("clientId") == "agenthub-blog" for g in grants), text[:200])

    status, _, text = call(opener, "GET", SSO + "/api/account/devices")
    devices = json_body(text).get("items", [])
    check("设备列表标记当前", status == 200 and len(devices) == 1 and devices[0].get("current") is True, text[:200])

    status, _, text = call(opener, "POST", SSO + "/api/account/password",
                           data=json.dumps({"currentPassword": "Passw0rd!2026", "newPassword": "NewPassw0rd!2026"}),
                           headers={"Content-Type": "application/json"})
    check("修改密码并踢其他设备", status == 200, text[:200])

    status, _, text = call(opener, "DELETE", SSO + "/api/account/grants/agenthub-portal")
    check("不存在的授权撤销返回 404", status == 404, text[:200])

    status, _, text = call(opener, "DELETE", SSO + "/api/account/grants/agenthub-blog")
    check("撤销博客授权", status == 200, text[:200])

    # 10. 未登录拦截与登出
    status, _, text = call(opener, "POST", SSO + "/api/auth/logout")
    check("登出成功", status == 200, text[:200])
    status, _, text = call(opener, "GET", SSO + "/api/account")
    check("登出后账号中心 401", status == 401, text[:200])

    status, _, text = call(opener, "POST", SSO + "/api/auth/login",
                           data=json.dumps({"account": username, "password": "NewPassw0rd!2026"}),
                           headers={"Content-Type": "application/json"})
    check("新密码可登录", status == 200 and json_body(text).get("loggedIn") is True, text[:200])

    # 11. 过期请求与错误客户端
    status, _, text = call(opener, "GET", f"{SSO}/api/oidc/pending?request_id=bogus")
    check("无效请求 404", status == 404, text[:200])

    status, headers, _ = call(opener, "GET", f"{SSO}/oidc/authorize?client_id=nope&redirect_uri=x&response_type=code")
    check("未知客户端回到错误页", status == 302 and "/oops?" in headers.get("Location", ""), headers.get("Location"))

    print("\n结果: %d 通过 / %d 失败" % (len(PASS), len(FAIL)))
    if FAIL:
        print("失败项: " + ", ".join(FAIL))
        sys.exit(1)


if __name__ == "__main__":
    main()
