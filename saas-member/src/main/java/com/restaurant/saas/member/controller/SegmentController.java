package com.restaurant.saas.member.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.member.dto.SegmentDtos;
import com.restaurant.saas.member.entity.MemSegment;
import com.restaurant.saas.member.service.SegmentService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.restaurant.saas.framework.security.RequiresPermission;

@RestController
@RequestMapping("/api/member/segments")
public class SegmentController {

    private final SegmentService segmentService;

    public SegmentController(SegmentService segmentService) {
        this.segmentService = segmentService;
    }

    @GetMapping
@RequiresPermission("member:segment:list")
    public R<List<MemSegment>> list() {
        return R.ok(segmentService.list(UserContextHolder.require()));
    }

    @PostMapping
@RequiresPermission("member:segment:write")
    public R<MemSegment> create(@RequestBody SegmentDtos.SegmentReq req) {
        return R.ok(segmentService.create(UserContextHolder.require(), req));
    }

    @PutMapping("/{id}")
@RequiresPermission("member:segment:write")
    public R<MemSegment> update(@PathVariable("id") Long id, @RequestBody SegmentDtos.SegmentReq req) {
        return R.ok(segmentService.update(UserContextHolder.require(), id, req));
    }

    @DeleteMapping("/{id}")
@RequiresPermission("member:segment:write")
    public R<Boolean> delete(@PathVariable("id") Long id) {
        segmentService.delete(UserContextHolder.require(), id);
        return R.ok(true);
    }

    @PostMapping("/preview")
@RequiresPermission("member:segment:list")
    public R<SegmentDtos.PreviewVO> preview(@RequestBody SegmentDtos.PreviewReq req) {
        return R.ok(segmentService.preview(UserContextHolder.require(), req));
    }

    @PostMapping("/{id}/refresh")
@RequiresPermission("member:segment:write")
    public R<Integer> refresh(@PathVariable("id") Long id) {
        return R.ok(segmentService.refresh(UserContextHolder.require(), id));
    }
}
