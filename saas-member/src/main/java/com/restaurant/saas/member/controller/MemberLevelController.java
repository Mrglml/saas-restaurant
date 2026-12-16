package com.restaurant.saas.member.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.member.entity.MemMemberLevel;
import com.restaurant.saas.member.service.MemberLevelService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/member/levels")
public class MemberLevelController {

    private final MemberLevelService levelService;

    public MemberLevelController(MemberLevelService levelService) {
        this.levelService = levelService;
    }

    @GetMapping
    public R<List<MemMemberLevel>> list() {
        return R.ok(levelService.list(UserContextHolder.require()));
    }

    @PostMapping
    public R<MemMemberLevel> create(@RequestBody MemMemberLevel req) {
        return R.ok(levelService.create(UserContextHolder.require(), req));
    }

    @PutMapping("/{id}")
    public R<MemMemberLevel> update(@PathVariable("id") Long id, @RequestBody MemMemberLevel req) {
        return R.ok(levelService.update(UserContextHolder.require(), id, req));
    }
}
