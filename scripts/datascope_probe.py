#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""食刻云 · 数据范围越权复现脚本（Python3 标准库，经网关 8100）。
对比 chain_admin(ALL) / brand_admin(BRAND) / store_mgr_101(STORE,101) / store_mgr_102(STORE,102)
对各列表接口的可见数据，判断数据范围是否收敛。
"""
import json
import urllib.request
import urllib.error

BASE = "http://127.0.0.1:8100"
ACCOUNTS = ["chain_admin", "brand_admin", "store_mgr_101", "store_mgr_102"]


def call(method, path, body=None, token=None):
    h = {"Content-Type": "application/json"}
    if token:
        h["Authorization"] = "Bearer " + token
    req = urllib.request.Request(BASE + path,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 headers=h, method=method)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return r.status, json.loads(r.read().decode())
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "ignore")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw[:200]}


def login(u):
    s, r = call("POST", "/api/auth/login",
                {"tenantCode": "weiduoduo", "username": u, "password": "123456"})
    return (r.get("data") or {}).get("accessToken"), (r.get("data") or {}).get("dataScope")


def brief_json(obj, limit=200):
    s = json.dumps(obj, ensure_ascii=False)
    return s[:limit]


def main():
    print("=== 数据范围复现：不同角色可见数据对比 ===\n")
    toks = {}
    for u in ACCOUNTS:
        t, ds = login(u)
        toks[u] = t
        print("登录 %-14s dataScope=%s token=%s" % (u, ds, bool(t)))
    print()

    # 1. 会员列表
    print("--- 1) GET /api/member/members （会员列表）---")
    for u in ACCOUNTS:
        s, r = call("GET", "/api/member/members?pageNum=1&pageSize=50", token=toks[u])
        d = r.get("data") or {}
        items = d.get("list") or []
        ids = [m.get("id") for m in items]
        stores = [m.get("registerStoreId") for m in items]
        print("%-14s code=%s total=%s ids=%s registerStoreIds=%s" % (u, r.get("code"), d.get("total"), ids, stores))

    # 2. 活动列表
    print("\n--- 2) GET /api/marketing/activities （活动列表）---")
    for u in ACCOUNTS:
        s, r = call("GET", "/api/marketing/activities?pageNum=1&pageSize=100", token=toks[u])
        d = r.get("data") or {}
        items = d.get("list") or []
        print("%-14s code=%s total=%s scopes=%s" % (
            u, r.get("code"), d.get("total"),
            [(a.get("id"), a.get("scopeType"), a.get("scopeId")) for a in items][:20]))

    # 3. 订单列表
    print("\n--- 3) GET /api/trade/orders （订单列表）---")
    for u in ACCOUNTS:
        s, r = call("GET", "/api/trade/orders?pageNum=1&pageSize=50", token=toks[u])
        d = r.get("data") or {}
        items = d.get("list") or []
        print("%-14s code=%s total=%s storeIds=%s" % (
            u, r.get("code"), d.get("total"), sorted(set(o.get("storeId") for o in items))))

    # 4. 报表
    print("\n--- 4) GET /api/trade/stats/orders （订单报表）---")
    for u in ACCOUNTS:
        s, r = call("GET", "/api/trade/stats/orders", token=toks[u])
        d = r.get("data") or {}
        print("%-14s code=%s totalOrders=%s paidOrders=%s" % (
            u, r.get("code"), d.get("totalOrders"), d.get("paidOrders")))

    # 5. 商品列表（门店）
    print("\n--- 5) GET /api/product/stores/101/products （门店101商品）---")
    for u in ACCOUNTS:
        s, r = call("GET", "/api/product/stores/101/products", token=toks[u])
        d = r.get("data")
        n = len(d) if isinstance(d, list) else "n/a"
        print("%-14s code=%s count=%s" % (u, r.get("code"), n))

    # 6. 门店列表
    print("\n--- 6) GET /api/org/stores （门店列表）---")
    for u in ACCOUNTS:
        s, r = call("GET", "/api/org/stores", token=toks[u])
        d = r.get("data") or {}
        items = d.get("list") if isinstance(d, dict) else d
        ids = [x.get("id") for x in (items or [])] if isinstance(items, list) else brief_json(d, 120)
        print("%-14s code=%s stores=%s" % (u, r.get("code"), ids))

    # 7. 券模板 / 券实例
    print("\n--- 7) GET /api/marketing/coupon-templates （券模板）---")
    for u in ACCOUNTS:
        s, r = call("GET", "/api/marketing/coupon-templates?pageNum=1&pageSize=50", token=toks[u])
        d = r.get("data") or {}
        items = d.get("list") or []
        print("%-14s code=%s total=%s scopes=%s" % (
            u, r.get("code"), d.get("total"),
            [(a.get("id"), a.get("scopeType"), a.get("scopeId")) for a in items][:20]))


if __name__ == "__main__":
    main()
