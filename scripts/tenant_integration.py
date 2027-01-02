"""通过演示站网关验证两个已知测试租户。只取消本次新建的未付款订单。"""
import json
import time
import uuid
from decimal import Decimal
from urllib.error import HTTPError
from urllib.request import Request, urlopen

GATEWAY = "http://127.0.0.1:8100/api"
STORE = 101
PRODUCT = 501


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def api(path, token=None, body=None, key=None, expected=0):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    if key:
        headers["Idempotency-Key"] = key
    data = None if body is None else json.dumps(body).encode()
    try:
        with urlopen(Request(GATEWAY + path, data, headers), timeout=20) as response:
            result = json.load(response)
    except HTTPError as exc:
        result = json.load(exc)
    code = result.get("code")
    require(code == expected, f"{path} returned code {code}, expected {expected}")
    return result.get("data")


def login(tenant, username, tenant_id):
    data = api("/auth/login", body={
        "tenantCode": tenant, "username": username, "password": "123456"
    })
    require(data["tenantId"] == tenant_id, "Unexpected demo tenant")
    return data["accessToken"]


def stock(token):
    products = api(f"/product/stores/{STORE}/products", token)
    return next(p["stock"] for p in products if p["productId"] == PRODUCT)


def main():
    owner = login("weiduoduo", "chain_admin", 1)
    other = login("xiaochen", "boss", 2)
    api("/trade/orders?pageNum=1&pageSize=1", other)
    print("PASS: both demo tenants authenticated")
    initial = stock(owner)
    require(initial > 0, "No available stock")
    body = {"storeId": STORE, "items": [{"productId": PRODUCT, "qty": 1}]}
    quote = api("/trade/calculate", owner, body)
    require(quote.get("calcHash") and Decimal(str(quote["payableAmount"])) > 0, "Invalid quote")
    body["calcHash"] = quote["calcHash"]
    key = "tenant-check-" + uuid.uuid4().hex
    print("Request:", key, flush=True)
    created = api("/trade/orders", owner, body, key)
    order_no = created["orderNo"]
    path = "/trade/orders/" + order_no
    print("Order:", order_no, flush=True)
    try:
        order = api(path, owner)
        require(order["storeId"] == STORE and order["status"] == "CREATED", "Unexpected order")
        require(order["payableAmount"] == quote["payableAmount"], "Quote changed")
        api(path, other, expected=40401)
        print("PASS: order visible to owner and absent for second tenant")
        replay = api("/trade/orders", owner, body, key)
        require(replay["orderNo"] == order_no, "Duplicate order")
        require(stock(owner) == initial - 1, "Unexpected stock after reservation")
        print("PASS: one reservation after two submissions")
    finally:
        closed = api(path + "/cancel", owner, {"reason": "租户集成验收"})
        require(closed["status"] == "CLOSED", "Check cancellation for " + order_no)
        for _ in range(10):
            if stock(owner) == initial:
                break
            time.sleep(1)
        else:
            raise RuntimeError("Check stock recovery for " + order_no)
        print("PASS: cancelled and stock restored", initial)


if __name__ == "__main__":
    main()
