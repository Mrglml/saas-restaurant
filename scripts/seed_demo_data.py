#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
一键生成演示数据（默认 100 名会员 + 100 笔订单 + 10 笔充值），经网关 API 写入，适用于本地与云上部署：
  python scripts/seed_demo_data.py --base http://127.0.0.1:8100
  python scripts/seed_demo_data.py --base http://<ECS公网IP>:8080 --members 100 --orders 100 --topups 10

约定：
- 会员手机号 13900000001 ~ 139000000NN（固定号段，重复运行不会重复建会员：已存在则复用）；
- 订单幂等键 seed-order-001 ~ NNN（重复运行返回同一订单并跳过已支付/已退款动作）；
- 订单分布：i%10==1 付款后全额退款（REFUNDED）、i%10==0 保留待支付（CREATED）、其余完成支付（PAID）；
  门店 101/102 交替，商品 501（门店 101 数量 2、门店 102 数量 1），走真实试算→下单→模拟支付回调→（退款）；
- 充值：对前 10 名会员各发起一笔 100 元充值并模拟支付成功（触发充值赠送规则）；
- 仅依赖 Python 3 标准库；网关需已启动、能登录（默认 weiduoduo / chain_admin / 123456，可用参数覆盖）。
"""
import argparse
import json
import sys
import time
import urllib.error
import urllib.request


class Client:
    def __init__(self, base):
        self.base = base.rstrip('/')
        self.token = None

    def call(self, path, method='GET', body=None, headers=None, auth=True, timeout=30):
        hdrs = {'Content-Type': 'application/json'}
        if headers:
            hdrs.update(headers)
        if auth and self.token:
            hdrs['Authorization'] = 'Bearer ' + self.token
        data = json.dumps(body, ensure_ascii=False).encode('utf-8') if body is not None else None
        req = urllib.request.Request(self.base + path, data=data, headers=hdrs, method=method)
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                raw = r.read().decode('utf-8', 'replace')
                try:
                    return json.loads(raw)
                except Exception:
                    return {'code': r.status, 'msg': raw[:200], 'data': None}
        except urllib.error.HTTPError as e:
            raw = e.read().decode('utf-8', 'replace')
            try:
                return json.loads(raw)
            except Exception:
                return {'code': e.code, 'msg': raw[:200], 'data': None}
        except Exception as e:  # 网络异常
            return {'code': -1, 'msg': str(e), 'data': None}


def ok(r):
    return isinstance(r, dict) and r.get('code') == 0


def main():
    ap = argparse.ArgumentParser(description='生成演示数据（会员/订单/充值）')
    ap.add_argument('--base', default='http://127.0.0.1:8100', help='网关地址；云上走 nginx 时用 http://<IP>:8080')
    ap.add_argument('--tenant', default='weiduoduo')
    ap.add_argument('--username', default='chain_admin')
    ap.add_argument('--password', default='123456')
    ap.add_argument('--members', type=int, default=100)
    ap.add_argument('--orders', type=int, default=100)
    ap.add_argument('--topups', type=int, default=10)
    ap.add_argument('--skip-orders', action='store_true')
    ap.add_argument('--skip-topups', action='store_true')
    args = ap.parse_args()

    c = Client(args.base)
    r = c.call('/api/auth/login', 'POST',
               {'tenantCode': args.tenant, 'username': args.username, 'password': args.password}, auth=False)
    if not ok(r):
        print('[FATAL] 登录失败:', r)
        sys.exit(1)
    c.token = r['data']['accessToken']
    print('[1/3] 登录成功: %s @ %s' % (args.username, args.base))

    # ---------- 会员 ----------
    member_ids = []
    created = reused = 0
    for i in range(1, args.members + 1):
        phone = '139%08d' % i
        name = '演示顾客%03d' % i
        r = c.call('/api/member/members', 'POST', {
            'phone': phone, 'name': name, 'nickname': name,
            'gender': 1 if i % 2 else 2, 'registerStoreId': 101 if i % 2 else 102
        })
        if ok(r):
            member_ids.append(r['data']['id'])
            created += 1
        else:
            # 已存在（40001 手机号已注册）→ 按手机号检索复用
            q = c.call('/api/member/members?pageNum=1&pageSize=10&keyword=' + phone)
            found = None
            if ok(q):
                for row in (q.get('data') or {}).get('list', []):
                    if row.get('phone') == phone:
                        found = row
                        break
            if found:
                member_ids.append(found['id'])
                reused += 1
            else:
                print('[WARN] 会员 %s 处理失败: %s %s' % (phone, r.get('code'), r.get('msg')))
        if i % 20 == 0:
            print('    会员进度 %d/%d（新建 %d，复用 %d）' % (i, args.members, created, reused))
    print('[2/3] 会员完成：目标 %d，新建 %d，复用 %d，可用 %d' % (args.members, created, reused, len(member_ids)))
    if not member_ids:
        print('[FATAL] 没有可用会员，终止')
        sys.exit(1)

    # ---------- 订单（试算 → 下单 → 模拟支付 → 部分退款） ----------
    if not args.skip_orders:
        order_ok = paid = refunded = unpaid = order_fail = 0
        for i in range(1, args.orders + 1):
            member_id = member_ids[(i - 1) % len(member_ids)]
            store_id = 101 if i % 2 else 102
            qty = 2 if store_id == 101 else 1
            items = [{'productId': 501, 'qty': qty}]
            calc = c.call('/api/trade/calculate', 'POST',
                          {'storeId': store_id, 'memberId': member_id, 'items': items})
            if not ok(calc):
                order_fail += 1
                print('[WARN] 订单 %d 试算失败: %s %s' % (i, calc.get('code'), calc.get('msg')))
                continue
            calc_data = calc['data']
            order = c.call('/api/trade/orders', 'POST', {
                'storeId': store_id, 'memberId': member_id, 'items': items,
                'calcHash': calc_data.get('calcHash')
            }, headers={'Idempotency-Key': 'seed-order-%03d' % i})
            if not ok(order):
                order_fail += 1
                print('[WARN] 订单 %d 下单失败: %s %s' % (i, order.get('code'), order.get('msg')))
                continue
            od = order['data']
            order_ok += 1
            order_no, pay_no, amount = od.get('orderNo'), od.get('payNo'), od.get('payableAmount')
            if i % 10 == 0:
                # 保留待支付
                unpaid += 1
            else:
                n = c.call('/api/pay/mock-notify', 'POST',
                           {'payNo': pay_no, 'amount': amount, 'success': True})
                if ok(n):
                    paid += 1
                else:
                    order_fail += 1
                    print('[WARN] 订单 %d 支付回调失败 payNo=%s: %s %s' % (i, pay_no, n.get('code'), n.get('msg')))
                if i % 10 == 1:
                    rf = c.call('/api/trade/orders/%s/refund' % order_no, 'POST', {'requestId': 'seed-' + order_no, 'reason': '演示数据-全额退款'})
                    if ok(rf) or rf.get('code') == 40904:
                        refunded += 1
                    else:
                        print('[WARN] 订单 %d 退款失败 %s: %s %s' % (i, order_no, rf.get('code'), rf.get('msg')))
            if i % 20 == 0:
                print('    订单进度 %d/%d（成功 %d，失败 %d）' % (i, args.orders, order_ok, order_fail))
        print('[3/3] 订单完成：目标 %d，落单 %d（支付成功 %d、退款 %d、待支付 %d），失败 %d'
              % (args.orders, order_ok, paid, refunded, unpaid, order_fail))

    # ---------- 充值（TOPUP 支付单 → 模拟回调，触发充赠规则） ----------
    if not args.skip_topups and args.topups > 0:
        top_ok = top_fail = 0
        for j in range(1, args.topups + 1):
            member_id = member_ids[(j - 1) % len(member_ids)]
            p = c.call('/api/pay/payments', 'POST',
                       {'bizType': 'TOPUP', 'amount': 100, 'storeId': 101, 'memberId': member_id})
            if not ok(p):
                top_fail += 1
                print('[WARN] 充值 %d 建单失败: %s %s' % (j, p.get('code'), p.get('msg')))
                continue
            pd = p['data']
            n = c.call('/api/pay/mock-notify', 'POST',
                       {'payNo': pd.get('payNo'), 'amount': pd.get('amount', '100.00'), 'success': True})
            if ok(n):
                top_ok += 1
            else:
                top_fail += 1
                print('[WARN] 充值 %d 回调失败: %s %s' % (j, n.get('code'), n.get('msg')))
        print('充值完成：成功 %d，失败 %d' % (top_ok, top_fail))

    # ---------- 汇总 ----------
    st = c.call('/api/trade/stats/orders')
    if ok(st):
        d = st['data']
        print('报表快照：总订单 %s，已支付 %s，退款 %s，支付金额 ¥%s，营销让利 ¥%s'
              % (d.get('totalOrders'), d.get('paidOrders'), d.get('refundOrders'), d.get('paidAmount'), d.get('promoAmount')))
    rp = c.call('/api/marketing/stats/coupon-points')
    if ok(rp):
        d = rp['data']
        print('券与积分：券总量 %s（已核销 %s），发奖积分 %s，发奖成长 %s，兑换 %s 次'
              % (d['coupon'].get('total'), d['coupon'].get('used'), d['points'].get('rewardPointsIssued'),
                 d['points'].get('rewardGrowthIssued'), d['points'].get('exchangeCount')))
    total = c.call('/api/member/members?pageNum=1&pageSize=1')
    if ok(total):
        print('会员总数：%s' % (total.get('data') or {}).get('total'))
    print('完成。用管理员登录后到 /dashboard、/report、/member/members、/trade/orders 查看。')


if __name__ == '__main__':
    main()
