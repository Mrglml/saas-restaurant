package com.restaurant.saas.trade.service;

/** 扫码点餐会话（由 C 端令牌还原）：绑定租户 + 门店 + 桌台 + 二维码版本 + 可选会员。 */
public class CustomerSession {
    private Long tenantId;
    private Long storeId;
    private Long tableId;
    private String tableNo;
    /** 签发给会话的二维码凭证，用于校验桌贴是否已被重置 */
    private String qrToken;
    /** 0 表示游客会话，>0 表示已绑定会员 */
    private Long memberId;
    /** 每次扫码生成的会话标识（同一桌不同顾客区分） */
    private String gid;

    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public Long getStoreId() { return storeId; }
    public void setStoreId(Long storeId) { this.storeId = storeId; }
    public Long getTableId() { return tableId; }
    public void setTableId(Long tableId) { this.tableId = tableId; }
    public String getTableNo() { return tableNo; }
    public void setTableNo(String tableNo) { this.tableNo = tableNo; }
    public String getQrToken() { return qrToken; }
    public void setQrToken(String qrToken) { this.qrToken = qrToken; }
    public Long getMemberId() { return memberId; }
    public void setMemberId(Long memberId) { this.memberId = memberId; }
    public String getGid() { return gid; }
    public void setGid(String gid) { this.gid = gid; }
}
