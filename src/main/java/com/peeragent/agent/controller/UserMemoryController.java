package com.peeragent.agent.controller;

import com.peeragent.agent.dto.UserMemoryItemResponse;
import com.peeragent.agent.security.CurrentUser;
import com.peeragent.agent.service.memory.UserProfileMemoryService;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/profile/memory")
/**
 * 【用户画像记忆接口实现】
 * 功能定位：当前用户画像记忆接口。学生可查看自己对话中沉淀的长期画像记忆，并删除单条记忆。
 *
 * 实现细节：
 * 1. 端点与权限：GET /api/profile/memory（记忆列表）、DELETE /api/profile/memory/{memoryId}（删除单条），
 *    均需登录（/api/** authenticated）；DELETE 为写请求，需携带 X-XSRF-TOKEN（CSRF）。
 * 2. 请求→处理→响应链路：列表 → 按 CurrentUser.id 查询 → UserMemoryItemResponse.from 组装；
 *    删除 → 按当前用户 id + memoryId 删除（用户隔离）。
 * 3. 入参/出参：出参 List<UserMemoryItemResponse>{id, type, summary, evidence, confidence, createdAt, updatedAt, lastSeenAt}；
 *    删除成功无响应体。
 * 4. 与服务的衔接：UserProfileMemoryService 从 MySQL 查询/删除画像记忆；记忆由 MemoryAgent 在对话中抽取沉淀，
 *    并在后续对话中由 MemoryAgent 语义召回。
 * 5. 边界与错误处理：删除只作用于当前用户自己的记忆，跨用户删除会被服务层过滤；无记忆时返回空列表。
 */
public class UserMemoryController {

    private final UserProfileMemoryService userProfileMemoryService;

    public UserMemoryController(UserProfileMemoryService userProfileMemoryService) {
        this.userProfileMemoryService = userProfileMemoryService;
    }

    @GetMapping
    public List<UserMemoryItemResponse> memories(@AuthenticationPrincipal CurrentUser currentUser) {
        return userProfileMemoryService.memoriesForUser(currentUser.getId()).stream()
                .map(UserMemoryItemResponse::from)
                .toList();
    }

    @DeleteMapping("/{memoryId}")
    public void delete(
            @AuthenticationPrincipal CurrentUser currentUser,
            @PathVariable Long memoryId
    ) {
        userProfileMemoryService.deleteMemory(currentUser.getId(), memoryId);
    }
}
