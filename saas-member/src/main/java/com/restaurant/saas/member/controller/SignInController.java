package com.restaurant.saas.member.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.member.dto.MemberDtos;
import com.restaurant.saas.member.service.SignInService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.restaurant.saas.framework.security.RequiresPermission;

/** 签到（无顾客端，由运营/联调按会员 ID 模拟签到）。 */
@RestController
@RequestMapping("/api/member")
public class SignInController {

    private final SignInService signInService;

    public SignInController(SignInService signInService) {
        this.signInService = signInService;
    }

    @PostMapping("/sign-in")
@RequiresPermission("member:signin:write")
    public R<MemberDtos.SignInVO> signIn(@RequestParam Long memberId) {
        return R.ok(signInService.signIn(UserContextHolder.require(), memberId));
    }
}
