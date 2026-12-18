package com.linlijiewu.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.Map;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** 接口 v0.8：他人的公开资料与发布的物品。 */
class UserProfileIntegrationTest extends BorrowTestSupport {
    @Test void profileIsPublicButHidesLoginNameAndContact() throws Exception {
        Account owner = account();
        mvc.perform(put("/api/users/me").contentType(MediaType.APPLICATION_JSON).header("Authorization", "Bearer " + owner.token())
                .content(json.writeValueAsBytes(Map.of("nickname", "【测试】小林", "contact", "私人联系方式", "bio", "【测试】周末都在"))))
                .andExpect(status().isOk());

        for (Account viewer : new Account[]{null, account(), owner}) {
            String body = read("/api/users/" + owner.id(), viewer).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.id").value(owner.id()))
                    .andExpect(jsonPath("$.data.nickname").value("【测试】小林"))
                    .andExpect(jsonPath("$.data.bio").value("【测试】周末都在"))
                    .andExpect(jsonPath("$.data.avatarUrl").doesNotExist())
                    .andExpect(jsonPath("$.data.joinedAt").isNotEmpty())
                    .andReturn().getResponse().getContentAsString();
            JsonNode data = json.readTree(body).path("data");
            assertThat(data.fieldNames()).toIterable().containsExactlyInAnyOrder("id", "nickname", "avatarUrl", "bio", "joinedAt");
            assertThat(body).doesNotContain("私人联系方式");
        }
    }

    @Test void unknownUserIsNotFoundAndMeStillMeansMyself() throws Exception {
        Account me = account();
        read("/api/users/999999999", null).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(40401));
        read("/api/users/999999999/items", null).andExpect(status().isNotFound());
        read("/api/users/abc", null).andExpect(status().isBadRequest());
        read("/api/users/me", null).andExpect(status().isUnauthorized());
        read("/api/users/me", me).andExpect(status().isOk()).andExpect(jsonPath("$.data.contact").value("私人联系方式"));
        read("/api/users/me/items", me).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
    }

    @Test void itemsOfUserSkipOfflineOnesAndPage() throws Exception {
        Account owner = account(), other = account();
        long first = item(owner), second = item(owner), hidden = item(owner), lent = item(owner);
        item(other);
        send("/api/items/" + hidden + "/offline", null, owner).andExpect(status().isOk());
        advance(borrow(lent, other), "BORROWING", owner, other);

        read("/api/users/" + owner.id() + "/items", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.list[0].id").value(lent))
                .andExpect(jsonPath("$.data.list[0].status").value("LENT"))
                .andExpect(jsonPath("$.data.list[1].id").value(second))
                .andExpect(jsonPath("$.data.list[2].id").value(first))
                .andExpect(jsonPath("$.data.list[0].isMine").doesNotExist())
                .andExpect(jsonPath("$.data.list[0].owner.id").value(owner.id()));
        read("/api/users/" + owner.id() + "/items?page=2&size=2", other).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.list.length()").value(1))
                .andExpect(jsonPath("$.data.list[0].id").value(first))
                .andExpect(jsonPath("$.data.list[0].isMine").value(false));
        read("/api/users/" + owner.id() + "/items", owner).andExpect(jsonPath("$.data.list[0].isMine").value(true));
        read("/api/users/" + owner.id() + "/items?size=51", null).andExpect(status().isBadRequest());
        // 本人的“我的发布”仍包含已下架物品
        read("/api/users/me/items", owner).andExpect(jsonPath("$.data.total").value(4));
    }
}
