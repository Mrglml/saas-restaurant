#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""食刻云 · 端到端冒烟测试（仅用 Python3 标准库，经网关 http://localhost:8100）。
覆盖：登录/鉴权、会员、商品、营销、交易、支付、报表核心链路 + 权限/幂等/错误码风险点。
用法：python scripts/e2e_smoke_test.py [--base http://127.0.0.1:8100]
"""
import json
import sys
import urllib.request
import urllib.error
import uuid

BASE = "http://127.0.0.1:8100"
if "--base" in sys.argv:
    BASE = sys.argv[sys.argv.index("--base") + 1].rstrip("/")

PASS = 0
FAIL = 0
RESULTS = []


def call(method, path, body=None, token=None, headers=None, direct=None):
    url = (direct or BASE) + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    h = {"Content-Type": "application/json"}
    if token:
        h["Authorization"] = "Bearer " + token
    if headers:
        h.update(headers)
    req = urllib.request.Request(url, data=data, headers=h, method=method)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return r.status, json.loads(r.read().decode("utf-8", "ignore"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "ignore")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw[:200]}
    except Exception as e:
        return -1, {"error": str(e)}


def check(name, cond, detail=""):
    global PASS, FAIL
    ok = bool(cond)
    if ok:
        PASS += 1
    else:
        FAIL += 1
    flag = "PASS" if ok else "FAIL"
    print("[%s] %s %s" % (flag, name, ("| " + str(detail)) if detail else ""))
    RESULTS.append((flag, name, detail))


def code_of(resp):
    return resp.get("code") if isinstance(resp, dict) else None


def main():
    print("=== 食刻云端到端冒烟测试 BASE=%s ===" % BASE)

    # 1. 登录 / 鉴权
    st, r = call("POST", "/api/auth/login",
                 {"tenantCode": "weiduoduo", "username": "chain_admin", "password": "123456"})
    check("登录 chain_admin HTTP200", st == 200, "http=%s code=%s" % (st, code_of(r)))
    token = (r.get("data") or {}).get("accessToken") if isinstance(r, dict) else None
    check("登录返回 accessToken", bool(token))
    if not token:
        print("!! 无法取得 token，终止后续需要鉴权的用例")
        summary()
        return

    st, r = call("GET", "/api/auth/me", token=token)
    check("GET /auth/me 身份聚合", st == 200 and code_of(r) == 0 and
          (r.get("data") or {}).get("dataScope") == "ALL", "code=%s" % code_of(r))

    # 2. 无 token 鉴权失败
    st, r = call("GET", "/api/system/users")
    check("无 token 访问返回 401/40101", st in (401, 403) or code_of(r) == 40101,
          "http=%s code=%s" % (st, code_of(r)))

    # 3. 会员域
    st, r = call("GET", "/api/member/members?pageNum=1&pageSize=5", token=token)
    check("会员分页", st == 200 and code_of(r) == 0 and ((r.get("data") or {}).get("total", 0) >= 2),
          "code=%s total=%s" % (code_of(r), (r.get("data") or {}).get("total")))

    st, r = call("GET", "/api/member/member-rules/effective?storeId=101", token=token)
    check("会员规则生效合并(门店101 DISCOUNT=0.90)", st == 200 and code_of(r) == 0,
          "code=%s" % code_of(r))

    # 4. 商品域
    st, r = call("GET", "/api/product/stores/101/products", token=token)
    pdata = r.get("data")
    plist = pdata if isinstance(pdata, list) else (pdata or {}).get("list", [])
    check("门店商品列表(生效价/来源)", st == 200 and code_of(r) == 0 and len(plist) > 0,
          "code=%s count=%s" % (code_of(r), len(plist)))

    st, r = call("GET", "/api/product/categories", token=token)
    check("商品分类树", st == 200 and code_of(r) == 0, "code=%s" % code_of(r))

    # 5. 营销域
    st, r = call("GET", "/api/marketing/activities?pageNum=1&pageSize=20", token=token)
    check("营销活动列表", st == 200 and code_of(r) == 0 and
          ((r.get("data") or {}).get("total", 0) >= 12), "code=%s" % code_of(r))

    st, r = call("GET", "/api/marketing/stats/coupon-points", token=token)
    check("券与积分报表", st == 200 and code_of(r) == 0, "code=%s" % code_of(r))

    # 6. 交易域：试算 -> 下单 -> 支付 -> 退款
    calc_body = {"storeId": 101, "memberId": 1001,
                 "items": [{"productId": 501, "qty": 2}, {"productId": 502, "qty": 1}]}
    st, r = call("POST", "/api/trade/calculate", calc_body, token=token)
    calc = r.get("data") if isinstance(r, dict) else None
    check("试算(8步计价)", st == 200 and code_of(r) == 0 and calc is not None,
          "code=%s payable=%s" % (code_of(r), (calc or {}).get("payableAmount")))
    calc_hash = (calc or {}).get("calcHash")

    idem = "e2e-smoke-" + uuid.uuid4().hex[:12]
    order_body = dict(calc_body)
    if calc_hash:
        order_body["calcHash"] = calc_hash
    st, r = call("POST", "/api/trade/orders", order_body, token=token,
                 headers={"Idempotency-Key": idem})
    order = r.get("data") if isinstance(r, dict) else None
    order_no = (order or {}).get("orderNo")
    check("下单(Idempotency-Key)", st == 200 and code_of(r) == 0 and bool(order_no),
          "code=%s orderNo=%s" % (code_of(r), order_no))

    if order_no:
        # 幂等重放：同 key 应返回同订单
        st, r2 = call("POST", "/api/trade/orders", order_body, token=token,
                      headers={"Idempotency-Key": idem})
        same = (r2.get("data") or {}).get("orderNo") == order_no
        check("幂等重放返回同订单", st == 200 and code_of(r2) == 0 and same,
              "code=%s orderNo=%s" % (code_of(r2), (r2.get("data") or {}).get("orderNo")))

        # 试算 calcHash 不一致 40904：改数量但沿用旧 hash
        bad = dict(calc_body)
        bad["items"] = [{"productId": 501, "qty": 3}]
        if calc_hash:
            bad["calcHash"] = calc_hash
        st, r3 = call("POST", "/api/trade/orders", bad, token=token,
                      headers={"Idempotency-Key": "e2e-bad-" + uuid.uuid4().hex[:10]})
        check("calcHash 不一致拦截(40904)", code_of(r3) == 40904, "code=%s" % code_of(r3))

        # 支付回调鉴权：网关已移除 mock-notify 白名单，未登录必须 401
        pay_no = "P" + order_no[1:]
        payable = str((calc or {}).get("payableAmount", "0"))
        st, r401 = call("POST", "/api/pay/mock-notify",
                        {"payNo": pay_no, "amount": payable, "success": True})
        check("未登录模拟支付回调被拒绝(401)", st == 401 and code_of(r401) == 40101,
              "http=%s code=%s" % (st, code_of(r401)))

        # 已登录经网关回调成功
        st, r4 = call("POST", "/api/pay/mock-notify",
                      {"payNo": pay_no, "amount": payable, "success": True}, token=token)
        check("模拟支付回调成功", st == 200 and code_of(r4) == 0,
              "code=%s payNo=%s amt=%s" % (code_of(r4), pay_no, payable))

        # 重复回调幂等
        st, r5 = call("POST", "/api/pay/mock-notify",
                      {"payNo": pay_no, "amount": payable, "success": True}, token=token)
        check("重复支付回调幂等", st == 200 and code_of(r5) == 0,
              "code=%s changed=%s" % (code_of(r5), (r5.get("data") or {}).get("changed")))

        # 金额不符 40903
        st, r6 = call("POST", "/api/pay/mock-notify",
                      {"payNo": pay_no, "amount": "0.01", "success": True}, token=token)
        check("支付金额不符拦截(40903/40904)", code_of(r6) in (40903, 40904),
              "code=%s" % code_of(r6))

        # 部分退款
        st, r7 = call("POST", "/api/trade/orders/%s/refund" % order_no,
                      {"requestId": "smoke-" + order_no, "amount": 1.00, "reason": "e2e部分退款"}, token=token)
        check("部分退款成功", st == 200 and code_of(r7) == 0, "code=%s" % code_of(r7))

    # 7. 报表
    st, r = call("GET", "/api/trade/stats/orders", token=token)
    check("订单数据报表", st == 200 and code_of(r) == 0 and
          (r.get("data") or {}).get("paidOrders", 0) >= 1, "code=%s" % code_of(r))

    # 8. 权限/数据范围：门店店长仅见本店
    st, r = call("POST", "/api/auth/login",
                 {"tenantCode": "weiduoduo", "username": "store_mgr_101", "password": "123456"})
    store_token = (r.get("data") or {}).get("accessToken") if isinstance(r, dict) else None
    check("门店店长登录", st == 200 and bool(store_token), "code=%s" % code_of(r))
    if store_token:
        st, r = call("GET", "/api/trade/stats/orders", token=store_token)
        d = r.get("data") or {}
        check("门店店长数据范围收敛(仅101)", st == 200 and code_of(r) == 0 and
              (d.get("topStores") is None or all(
                  (s.get("storeId") == 101 for s in d.get("topStores", [])))),
              "code=%s keys=%s" % (code_of(r), list(d.keys())[:5]))

    # 9. 内部接口不对外
    st, r = call("GET", "/internal/marketing/members/1001/coupons?tenantId=1")
    check("/internal/** 网关不转发", st in (404, 403) or code_of(r) in (40401, 404),
          "http=%s code=%s" % (st, code_of(r)))

    summary()


def summary():
    total = PASS + FAIL
    print("\n=== 汇总：共 %d 项，通过 %d，失败 %d ===" % (total, PASS, FAIL))
    if FAIL:
        print("失败项：")
        for flag, name, detail in RESULTS:
            if flag == "FAIL":
                print("  - %s | %s" % (name, detail))
        sys.exit(1)
    else:
        print("结论：端到端冒烟全部通过。")


if __name__ == "__main__":
    main()
