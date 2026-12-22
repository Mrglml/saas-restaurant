package com.restaurant.saas.member.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.member.entity.MemMemberLevel;
import com.restaurant.saas.member.mapper.MemMemberLevelMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 会员等级表（可配置：名称/成长门槛/权益折扣/图标/权益 JSON）。 */
@Service
public class MemberLevelService {

    private final MemMemberLevelMapper levelMapper;

    public MemberLevelService(MemMemberLevelMapper levelMapper) {
        this.levelMapper = levelMapper;
    }

    public List<MemMemberLevel> list(UserContext ctx) {
        return levelMapper.selectList(new LambdaQueryWrapper<MemMemberLevel>()
                .eq(MemMemberLevel::getTenantId, ctx.getTenantId())
                .orderByAsc(MemMemberLevel::getLevelNo));
    }

    public MemMemberLevel create(UserContext ctx, MemMemberLevel req) {
        requireConfigManage(ctx);
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        validate(req);
        Long tenantId = ctx.getTenantId();
        Integer count = levelMapper.selectCount(new LambdaQueryWrapper<MemMemberLevel>()
                .eq(MemMemberLevel::getTenantId, tenantId)
                .eq(MemMemberLevel::getLevelNo, req.getLevelNo()));
        if (count != null && count > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "等级序号已存在: " + req.getLevelNo());
        }
        LocalDateTime now = LocalDateTime.now();
        MemMemberLevel row = new MemMemberLevel();
        row.setTenantId(tenantId);
        row.setLevelNo(req.getLevelNo());
        row.setName(req.getName().trim());
        row.setGrowthThreshold(req.getGrowthThreshold() == null ? 0 : req.getGrowthThreshold());
        row.setBenefitDiscount(req.getBenefitDiscount() == null ? BigDecimal.ZERO : req.getBenefitDiscount());
        row.setIcon(req.getIcon() == null ? "" : req.getIcon());
        row.setRightsJson(req.getRightsJson());
        row.setStatus(req.getStatus() == null ? 1 : req.getStatus());
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        levelMapper.insert(row);
        return row;
    }

    public MemMemberLevel update(UserContext ctx, Long id, MemMemberLevel req) {
        requireConfigManage(ctx);
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        Long tenantId = ctx.getTenantId();
        MemMemberLevel row = levelMapper.selectById(id);
        if (row == null || !tenantId.equals(row.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "等级不存在");
        }
        if (req.getLevelNo() != null && !req.getLevelNo().equals(row.getLevelNo())) {
            validateLevelNo(req.getLevelNo());
            Integer count = levelMapper.selectCount(new LambdaQueryWrapper<MemMemberLevel>()
                    .eq(MemMemberLevel::getTenantId, tenantId)
                    .eq(MemMemberLevel::getLevelNo, req.getLevelNo())
                    .ne(MemMemberLevel::getId, id));
            if (count != null && count > 0) {
                throw new BizException(ErrorCode.BAD_REQUEST, "等级序号已存在: " + req.getLevelNo());
            }
            row.setLevelNo(req.getLevelNo());
        }
        if (req.getName() != null) {
            if (req.getName().trim().isEmpty()) throw new BizException(ErrorCode.BAD_REQUEST, "等级名称不能为空");
            row.setName(req.getName().trim());
        }
        if (req.getGrowthThreshold() != null) {
            if (req.getGrowthThreshold() < 0) throw new BizException(ErrorCode.BAD_REQUEST, "成长门槛不能为负");
            row.setGrowthThreshold(req.getGrowthThreshold());
        }
        if (req.getBenefitDiscount() != null) {
            checkDiscount(req.getBenefitDiscount());
            row.setBenefitDiscount(req.getBenefitDiscount());
        }
        if (req.getIcon() != null) row.setIcon(req.getIcon());
        if (req.getRightsJson() != null) row.setRightsJson(req.getRightsJson());
        if (req.getStatus() != null) {
            if (req.getStatus() != 0 && req.getStatus() != 1) {
                throw new BizException(ErrorCode.BAD_REQUEST, "status 仅支持 0/1");
            }
            row.setStatus(req.getStatus());
        }
        row.setUpdatedAt(LocalDateTime.now());
        levelMapper.updateById(row);
        return row;
    }

    private void validate(MemMemberLevel req) {
        validateLevelNo(req.getLevelNo());
        if (!StringUtils.hasText(req.getName())) throw new BizException(ErrorCode.BAD_REQUEST, "等级名称不能为空");
        if (req.getGrowthThreshold() != null && req.getGrowthThreshold() < 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "成长门槛不能为负");
        }
        if (req.getBenefitDiscount() != null) checkDiscount(req.getBenefitDiscount());
        if (req.getStatus() != null && req.getStatus() != 0 && req.getStatus() != 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "status 仅支持 0/1");
        }
    }

    private void validateLevelNo(Integer levelNo) {
        if (levelNo == null || levelNo < 1 || levelNo > 10) {
            throw new BizException(ErrorCode.BAD_REQUEST, "levelNo 取值范围 1~10");
        }
    }

    private void checkDiscount(BigDecimal d) {
        if (d.compareTo(BigDecimal.ZERO) < 0 || d.compareTo(BigDecimal.ONE) > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "benefitDiscount 取值范围 0~1");
        }
    }

    /** 租户级等级配置仅连锁/品牌管理员可维护，门店账号只读（DEF-006）。 */
    private void requireConfigManage(UserContext ctx) {
        String ds = ctx == null ? null : ctx.getDataScope();
        if ("STORE".equals(ds) || "CUSTOM".equals(ds)) {
            throw new BizException(ErrorCode.FORBIDDEN, "门店账号不可修改租户级会员等级");
        }
    }
}
