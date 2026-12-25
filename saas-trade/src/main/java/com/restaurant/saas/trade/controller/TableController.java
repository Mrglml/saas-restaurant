package com.restaurant.saas.trade.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.framework.security.RequiresPermission;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.entity.TradeDiningTable;
import com.restaurant.saas.trade.service.DiningTableService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 桌台管理（扫码点餐）：桌台 CRUD、启停、重置二维码；按后台数据范围收敛。 */
@RestController
@RequestMapping("/api/trade/tables")
public class TableController {

    private final DiningTableService tableService;

    public TableController(DiningTableService tableService) {
        this.tableService = tableService;
    }

    @GetMapping
    @RequiresPermission("trade:table:list")
    public R<List<TradeDiningTable>> list(@RequestParam(required = false) Long storeId,
                                          @RequestParam(required = false) String keyword,
                                          @RequestParam(required = false) Integer status) {
        return R.ok(tableService.list(UserContextHolder.require(), storeId, keyword, status));
    }

    @PostMapping
    @RequiresPermission("trade:table:write")
    public R<TradeDiningTable> create(@RequestBody TradeDtos.TableCreateReq req) {
        return R.ok(tableService.create(UserContextHolder.require(), req));
    }

    @PutMapping("/{id}")
    @RequiresPermission("trade:table:write")
    public R<TradeDiningTable> update(@PathVariable("id") Long id, @RequestBody TradeDtos.TableUpdateReq req) {
        return R.ok(tableService.update(UserContextHolder.require(), id, req));
    }

    @PutMapping("/{id}/status")
    @RequiresPermission("trade:table:write")
    public R<TradeDiningTable> updateStatus(@PathVariable("id") Long id,
                                            @RequestBody TradeDtos.TableStatusReq req) {
        return R.ok(tableService.updateStatus(UserContextHolder.require(), id, req));
    }

    @PostMapping("/{id}/reset-qr")
    @RequiresPermission("trade:table:write")
    public R<TradeDiningTable> resetQr(@PathVariable("id") Long id) {
        return R.ok(tableService.resetQr(UserContextHolder.require(), id));
    }

    @DeleteMapping("/{id}")
    @RequiresPermission("trade:table:write")
    public R<Boolean> delete(@PathVariable("id") Long id) {
        return R.ok(tableService.delete(UserContextHolder.require(), id));
    }
}
