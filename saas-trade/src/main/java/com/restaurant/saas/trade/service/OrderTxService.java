package com.restaurant.saas.trade.service;

import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.entity.TradeGroupBuyGroup;
import com.restaurant.saas.trade.entity.TradeGroupBuyMember;
import com.restaurant.saas.trade.entity.TradeOrder;
import com.restaurant.saas.trade.entity.TradeOrderItem;
import com.restaurant.saas.trade.entity.TradeOrderPromo;
import com.restaurant.saas.trade.mapper.TradeGroupBuyGroupMapper;
import com.restaurant.saas.trade.mapper.TradeGroupBuyMemberMapper;
import com.restaurant.saas.trade.mapper.TradeOrderItemMapper;
import com.restaurant.saas.trade.mapper.TradeOrderMapper;
import com.restaurant.saas.trade.mapper.TradeOrderPromoMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 本地库写操作（独立 Bean，保证 @Transactional 走代理；跨服务调用不放事务内）。 */
@Service
public class OrderTxService {

    private final TradeOrderMapper orderMapper;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    /** 挂单版本与落单在同一事务内校验。另一台收银机已改菜时交由下单流程补偿库存。 */
    @Transactional(rollbackFor = Exception.class)
    public void finalizeTab(TradeOrder order, String revision, TradeOrder upd,
                            List<TradeOrderItem> items, List<TradeOrderPromo> promos) {
        int n = db.update("DELETE FROM trade_pos_tab WHERE tenant_id=? AND store_id=? AND table_id=? AND revision=?",
                order.getTenantId(), order.getStoreId(), order.getTableId(), revision);
        if (n != 1) throw new BizException(ErrorCode.STATE_CHANGED, "挂单已变化，请重新取单");
        finalizeOrder(upd, items, promos);
    }
    private final TradeOrderItemMapper itemMapper;
    private final TradeOrderPromoMapper promoMapper;
    private final TradeGroupBuyGroupMapper groupMapper;
    private final TradeGroupBuyMemberMapper groupMemberMapper;

    public OrderTxService(TradeOrderMapper orderMapper, TradeOrderItemMapper itemMapper, TradeOrderPromoMapper promoMapper,
                          TradeGroupBuyGroupMapper groupMapper, TradeGroupBuyMemberMapper groupMemberMapper,
                          org.springframework.jdbc.core.JdbcTemplate db) {
        this.db = db;
        this.orderMapper = orderMapper;
        this.itemMapper = itemMapper;
        this.promoMapper = promoMapper;
        this.groupMapper = groupMapper;
        this.groupMemberMapper = groupMemberMapper;
    }

    /** 普通订单落单：回填占位订单 + 写明细 + 写活动/券/积分明细。 */
    @Transactional(rollbackFor = Exception.class)
    public void finalizeOrder(TradeOrder upd, List<TradeOrderItem> items, List<TradeOrderPromo> promos) {
        if(db.update("UPDATE trade_order SET recovery_at=NULL,recovery_stock=NULL,recovery_steps=0 "
                +"WHERE id=? AND aborting=0 AND status='CREATED' AND calc_hash=''",upd.getId())!=1
                || orderMapper.updateById(upd)!=1)
            throw new BizException(ErrorCode.STATE_CHANGED,"订单已取消，不能继续落单");
        for (TradeOrderItem it : items) itemMapper.insert(it);
        for (TradeOrderPromo p : promos) promoMapper.insert(p);
    }

    /** 秒杀订单落单。 */
    @Transactional(rollbackFor = Exception.class)
    public void insertSeckillOrder(TradeOrder order, TradeOrderItem item, TradeOrderPromo promo) {
        orderMapper.insert(order);
        item.setOrderId(order.getId());
        itemMapper.insert(item);
        promo.setOrderId(order.getId());
        promoMapper.insert(promo);
    }

    /** 开团：团 + 订单 + 明细 + 团长记录（同一本地事务，团 id 回填订单 group_id）。 */
    @Transactional(rollbackFor = Exception.class)
    public void insertGroupWithOrder(TradeGroupBuyGroup group, TradeOrder order, TradeOrderItem item,
                                     TradeOrderPromo promo, TradeGroupBuyMember member) {
        groupMapper.insert(group);
        order.setGroupId(group.getId());
        orderMapper.insert(order);
        item.setOrderId(order.getId());
        itemMapper.insert(item);
        promo.setOrderId(order.getId());
        promoMapper.insert(promo);
        member.setGroupId(group.getId());
        groupMemberMapper.insert(member);
    }

    /** 参团：成员占位（唯一键防重复）+ 团名额条件更新（满员置 SUCCESS）+ 订单落单。 */
    @Transactional(rollbackFor = Exception.class)
    public void joinGroup(TradeGroupBuyGroup group, TradeOrder order, TradeOrderItem item,
                          TradeOrderPromo promo, TradeGroupBuyMember member) {
        member.setGroupId(group.getId());
        groupMemberMapper.insert(member);
        int rows = groupMapper.joinGroup(group.getTenantId(), group.getId());
        if (rows == 0) {
            throw new BizException(ErrorCode.GROUP_BUY_FULL_OR_EXPIRED, "拼团已满或已过期");
        }
        order.setGroupId(group.getId());
        orderMapper.insert(order);
        item.setOrderId(order.getId());
        itemMapper.insert(item);
        promo.setOrderId(order.getId());
        promoMapper.insert(promo);
    }
}
