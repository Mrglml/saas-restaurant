package com.restaurant.saas.product.controller;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.framework.security.RequiresPermission;
import com.restaurant.saas.product.service.SalesMenuService;
import com.restaurant.saas.product.service.SalesMenuService.Menu;
import java.util.*;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/product/menus")
@RequiresPermission("product:product:write")
@RequiredArgsConstructor
public class SalesMenuController {
    private final SalesMenuService service;
    private final JdbcTemplate db;
    private UserContext user(){return UserContextHolder.require();}

    @GetMapping
    public R<List<Menu>> list(){return R.ok(service.list(user()));}

    @PostMapping
    public R<Menu> save(@RequestBody Menu menu){
        try {return R.ok(service.save(user(),menu));}
        catch(DuplicateKeyException ex){throw new BizException(ErrorCode.BAD_REQUEST,"菜单名称已存在");}
    }

    @GetMapping("/{id}/history")
    public R<List<Menu>> history(@PathVariable("id") long id){return R.ok(service.history(user(),id));}

    @Data
    public static class Photo {
        private String title;
        private String photo;
    }

    @GetMapping("/photos")
    public R<List<Map<String,Object>>> photos(@RequestParam(value="before",required=false) Long before){
        return R.ok(db.queryForList("SELECT id,title,photo FROM prod_photo WHERE tenant_id=? AND id<? ORDER BY id DESC LIMIT 12",
                service.tenant(user()),before==null?Long.MAX_VALUE:before));
    }

    @PostMapping("/photos")
    public R<Boolean> upload(@RequestBody Photo req){
        Long t=service.tenant(user());
        String data=req.photo;
        if(req.title==null || req.title.trim().isEmpty() || req.title.length()>64 || data==null || data.length()>68000
                || !data.startsWith("data:image/webp;base64,UklGR") || !data.substring(23).matches("[A-Za-z0-9+/]+=*"))
            throw new BizException(ErrorCode.BAD_REQUEST,"请填写图片名称并选择有效的 WebP 封面");
        db.update("INSERT INTO prod_photo(tenant_id,title,photo) VALUES(?,?,?)",t,req.title.trim(),data);
        return R.ok(true);
    }

    @DeleteMapping("/photos/{id}")
    public R<Boolean> remove(@PathVariable("id") long id) {
        return R.ok(db.update("DELETE FROM prod_photo WHERE id=? AND tenant_id=?",id,service.tenant(user()))==1);
    }

    @PostMapping("/prices")
    public R<Boolean> prices(@RequestBody List<SalesMenuService.Adjustment> items){
        service.adjust(user(),items);
        return R.ok(true);
    }

    @GetMapping("/prices")
    public R<List<Map<String,Object>>> prices(){
        return R.ok(db.queryForList("SELECT h.*,p.name FROM prod_price_history h JOIN prod_product p ON p.tenant_id=h.tenant_id AND h.product_id=p.id WHERE h.tenant_id=? ORDER BY h.id DESC LIMIT 100",service.tenant(user())));
    }
}
