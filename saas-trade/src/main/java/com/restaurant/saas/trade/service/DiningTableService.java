package com.restaurant.saas.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.entity.TradeDiningTable;
import com.restaurant.saas.trade.mapper.TradeDiningTableMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 门店桌台（扫码点餐二维码主数据）：
 * 列表/写路径沿用后台数据范围（ALL 不限；BRAND 本品牌门店；STORE/CUSTOM 授权门店）；
 * 一桌一码，qr_token 可重置使旧桌贴立即失效；停用桌台扫码会被拒绝。
 */
@Service
public class DiningTableService {

    private static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int QR_TOKEN_LENGTH = 24;

    private final TradeDiningTableMapper tableMapper;
    private final TradeSupport support;
    private final OrgLookupService orgLookup;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    private void requireNoTab(TradeDiningTable row) {
        db.queryForObject("SELECT id FROM trade_dining_table WHERE tenant_id=? AND id=? FOR UPDATE",
                Long.class,row.getTenantId(),row.getId());
        if (!db.queryForList("SELECT table_id FROM trade_pos_tab WHERE tenant_id=? AND store_id=? AND table_id=? FOR UPDATE",
                Long.class,row.getTenantId(),row.getStoreId(),row.getId()).isEmpty()) {
            throw new BizException(ErrorCode.STATE_CHANGED, "桌台有未结挂单，请先结账或撤销挂单");
        }
    }

    public DiningTableService(TradeDiningTableMapper tableMapper, TradeSupport support, OrgLookupService orgLookup,
                              org.springframework.jdbc.core.JdbcTemplate db) {
        this.db = db;
        this.tableMapper = tableMapper;
        this.support = support;
        this.orgLookup = orgLookup;
    }

    public List<TradeDiningTable> list(UserContext ctx, Long storeId, String keyword, Integer status) {
        LambdaQueryWrapper<TradeDiningTable> qw = new LambdaQueryWrapper<TradeDiningTable>()
                .eq(TradeDiningTable::getTenantId, ctx.getTenantId());
        if (storeId != null) {
            support.assertStoreAccess(ctx, storeId);
            qw.eq(TradeDiningTable::getStoreId, storeId);
        } else {
            String scope = ctx.getDataScope();
            if ("ALL".equals(scope)) {
                // 不限
            } else if ("BRAND".equals(scope)) {
                List<Long> storeIds = orgLookup.listStoreIdsByBrand(ctx.getTenantId(), ctx.getBrandId());
                if (storeIds.isEmpty()) return new ArrayList<>();
                qw.in(TradeDiningTable::getStoreId, storeIds);
            } else if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
                if (ctx.getStoreIds() == null || ctx.getStoreIds().isEmpty()) return new ArrayList<>();
                qw.in(TradeDiningTable::getStoreId, ctx.getStoreIds());
            } else {
                return new ArrayList<>();
            }
        }
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            qw.and(w -> w.like(TradeDiningTable::getTableNo, kw).or().like(TradeDiningTable::getName, kw));
        }
        if (status != null) qw.eq(TradeDiningTable::getStatus, status);
        qw.orderByAsc(TradeDiningTable::getStoreId).orderByAsc(TradeDiningTable::getId);
        return tableMapper.selectList(qw);
    }

    public TradeDiningTable create(UserContext ctx, TradeDtos.TableCreateReq req) {
        if (req == null || req.getStoreId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "storeId 必填");
        }
        support.assertStoreAccess(ctx, req.getStoreId());
        String tableNo = requireTableNo(req.getTableNo());
        String name = normalizeName(req.getName(), tableNo);
        int capacity = normalizeCapacity(req.getCapacity());
        assertTableNoUnique(ctx.getTenantId(), req.getStoreId(), tableNo, null);
        LocalDateTime now = LocalDateTime.now();
        TradeDiningTable row = new TradeDiningTable();
        row.setTenantId(ctx.getTenantId());
        row.setStoreId(req.getStoreId());
        row.setTableNo(tableNo);
        row.setName(name);
        row.setCapacity(capacity);
        row.setQrToken(newQrToken());
        row.setStatus(1);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        try {
            tableMapper.insert(row);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该门店已存在桌号: " + tableNo);
        }
        return row;
    }

    @org.springframework.transaction.annotation.Transactional
    public TradeDiningTable update(UserContext ctx, Long id, TradeDtos.TableUpdateReq req) {
        TradeDiningTable row = requireTable(ctx.getTenantId(), id);
        support.assertStoreAccess(ctx, row.getStoreId());
        String tableNo = req == null || req.getTableNo() == null ? row.getTableNo() : requireTableNo(req.getTableNo());
        if (!tableNo.equals(row.getTableNo())) {
            requireNoTab(row);
            assertTableNoUnique(ctx.getTenantId(), row.getStoreId(), tableNo, row.getId());
        }
        if (req != null && req.getName() != null) row.setName(normalizeName(req.getName(), tableNo));
        else if (!tableNo.equals(row.getTableNo()) && !StringUtils.hasText(row.getName())) row.setName(tableNo);
        if (req != null && req.getCapacity() != null) row.setCapacity(normalizeCapacity(req.getCapacity()));
        row.setTableNo(tableNo);
        row.setUpdatedAt(LocalDateTime.now());
        try {
            tableMapper.updateById(row);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该门店已存在桌号: " + tableNo);
        }
        return row;
    }

    @org.springframework.transaction.annotation.Transactional
    public TradeDiningTable updateStatus(UserContext ctx, Long id, TradeDtos.TableStatusReq req) {
        Integer status = req == null ? null : req.getStatus();
        if (status == null || (status != 0 && status != 1)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "status 仅支持 0（停用）/1（启用）");
        }
        TradeDiningTable row = requireTable(ctx.getTenantId(), id);
        support.assertStoreAccess(ctx, row.getStoreId());
        if (status == 0) requireNoTab(row);
        row.setStatus(status);
        row.setUpdatedAt(LocalDateTime.now());
        tableMapper.updateById(row);
        return row;
    }

    /** 重置点餐二维码：旧桌贴二维码立即失效（已建立的 C 端会话也因 qr 版本不匹配失效）。 */
    public TradeDiningTable resetQr(UserContext ctx, Long id) {
        TradeDiningTable row = requireTable(ctx.getTenantId(), id);
        support.assertStoreAccess(ctx, row.getStoreId());
        row.setQrToken(newQrToken());
        row.setUpdatedAt(LocalDateTime.now());
        tableMapper.updateById(row);
        return row;
    }

    /** 删除桌台：历史堂食订单保留桌号快照；桌贴二维码随记录删除而失效。 */
    @org.springframework.transaction.annotation.Transactional
    public boolean delete(UserContext ctx, Long id) {
        TradeDiningTable row = requireTable(ctx.getTenantId(), id);
        support.assertStoreAccess(ctx, row.getStoreId());
        requireNoTab(row);
        tableMapper.deleteById(row.getId());
        return true;
    }

    // ===================== 内部工具 =====================

    public TradeDiningTable requireTable(Long tenantId, Long id) {
        TradeDiningTable row = id == null ? null : tableMapper.selectById(id);
        if (row == null || !tenantId.equals(row.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "桌台不存在: " + id);
        }
        return row;
    }

    public TradeDiningTable findByQrToken(String qrToken) {
        if (!StringUtils.hasText(qrToken)) return null;
        List<TradeDiningTable> rows = tableMapper.selectList(new LambdaQueryWrapper<TradeDiningTable>()
                .eq(TradeDiningTable::getQrToken, qrToken.trim()).last("LIMIT 1"));
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void assertTableNoUnique(Long tenantId, Long storeId, String tableNo, Long excludeId) {
        LambdaQueryWrapper<TradeDiningTable> qw = new LambdaQueryWrapper<TradeDiningTable>()
                .eq(TradeDiningTable::getTenantId, tenantId)
                .eq(TradeDiningTable::getStoreId, storeId)
                .eq(TradeDiningTable::getTableNo, tableNo);
        if (excludeId != null) qw.ne(TradeDiningTable::getId, excludeId);
        Integer cnt = tableMapper.selectCount(qw);
        if (cnt != null && cnt > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该门店已存在桌号: " + tableNo);
        }
    }

    private static String requireTableNo(String raw) {
        if (!StringUtils.hasText(raw)) throw new BizException(ErrorCode.BAD_REQUEST, "桌号不能为空");
        String tableNo = raw.trim();
        if (tableNo.length() > 32) throw new BizException(ErrorCode.BAD_REQUEST, "桌号长度不能超过 32");
        return tableNo;
    }

    private static String normalizeName(String raw, String tableNo) {
        String name = StringUtils.hasText(raw) ? raw.trim() : tableNo;
        if (name.length() > 64) throw new BizException(ErrorCode.BAD_REQUEST, "桌台名称长度不能超过 64");
        return name;
    }

    private static int normalizeCapacity(Integer capacity) {
        if (capacity == null) return 4;
        if (capacity < 1 || capacity > 99) throw new BizException(ErrorCode.BAD_REQUEST, "座位数范围 1~99");
        return capacity;
    }

    static String newQrToken() {
        StringBuilder sb = new StringBuilder(QR_TOKEN_LENGTH);
        for (int i = 0; i < QR_TOKEN_LENGTH; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }
}
