package com.restaurant.saas.member.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.member.dto.TagDtos;
import com.restaurant.saas.member.entity.MemTag;
import com.restaurant.saas.member.service.TagService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/member/tags")
public class TagController {

    private final TagService tagService;

    public TagController(TagService tagService) {
        this.tagService = tagService;
    }

    @GetMapping
    public R<List<MemTag>> list() {
        return R.ok(tagService.list(UserContextHolder.require()));
    }

    @PostMapping
    public R<MemTag> create(@RequestBody TagDtos.TagReq req) {
        return R.ok(tagService.create(UserContextHolder.require(), req));
    }

    @PutMapping("/{id}")
    public R<MemTag> update(@PathVariable("id") Long id, @RequestBody TagDtos.TagReq req) {
        return R.ok(tagService.update(UserContextHolder.require(), id, req));
    }

    @DeleteMapping("/{id}")
    public R<Boolean> delete(@PathVariable("id") Long id) {
        tagService.delete(UserContextHolder.require(), id);
        return R.ok(true);
    }
}
