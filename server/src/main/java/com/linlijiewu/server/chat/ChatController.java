package com.linlijiewu.server.chat;

import java.util.List;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import com.linlijiewu.server.auth.AuthContext;
import com.linlijiewu.server.auth.RequireLogin;
import com.linlijiewu.server.common.ApiResponse;

@RestController
@RequireLogin
@RequestMapping("/api/conversations")
public class ChatController {
    private final ChatTransactions transactions;
    private final ChatQueries queries;
    private final ChatService service;
    public ChatController(ChatTransactions transactions, ChatQueries queries, ChatService service) {
        this.transactions = transactions; this.queries = queries; this.service = service;
    }
    @PostMapping
    public ApiResponse<ChatModels.Conversation> open(@Valid @RequestBody ChatModels.Open body, HttpServletRequest request) {
        return ApiResponse.success(transactions.open(body.itemId(), AuthContext.require(request)));
    }
    @GetMapping
    public ApiResponse<ChatModels.Page<ChatModels.Conversation>> list(@RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size, HttpServletRequest request) {
        return ApiResponse.success(queries.list(AuthContext.require(request), page, size));
    }
    @GetMapping("/unread")
    public ApiResponse<Map<String, Long>> unread(HttpServletRequest request) {
        return ApiResponse.success(Map.of("unread", queries.unreadTotal(AuthContext.require(request))));
    }
    @GetMapping("/{id}/messages")
    public ApiResponse<List<ChatModels.Message>> messages(@PathVariable long id,
            @RequestParam(required = false) Long beforeId, @RequestParam(required = false) Long afterId,
            @RequestParam(defaultValue = "30") int limit, HttpServletRequest request) {
        return ApiResponse.success(queries.messages(id, AuthContext.require(request), beforeId, afterId, limit));
    }
    @PostMapping("/{id}/messages")
    public ApiResponse<ChatModels.Message> send(@PathVariable long id, @Valid @RequestBody ChatModels.Send body, HttpServletRequest request) {
        return ApiResponse.success(service.send(id, AuthContext.require(request), body));
    }
    @PostMapping("/{id}/read")
    public ApiResponse<Map<String, Integer>> read(@PathVariable long id, HttpServletRequest request) {
        transactions.read(id, AuthContext.require(request));
        return ApiResponse.success(Map.of("unread", 0));
    }
}
