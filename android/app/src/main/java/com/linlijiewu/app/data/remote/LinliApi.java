package com.linlijiewu.app.data.remote;

import retrofit2.Call;
import retrofit2.http.DELETE;
import retrofit2.http.GET;
import retrofit2.http.POST;
import retrofit2.http.PUT;
import retrofit2.http.Body;
import retrofit2.http.Path;
import retrofit2.http.Query;
import retrofit2.http.Multipart;
import retrofit2.http.Part;
import okhttp3.MultipartBody;

public interface LinliApi {
    @GET("items")
    Call<ApiResponse<ItemData.Page>> nearby(@Query("lat") double lat, @Query("lng") double lng,
            @Query("radius") int radius, @Query("keyword") String keyword, @Query("category") String category,
            @Query("page") int page, @Query("size") int size);
    @POST("borrows")
    Call<ApiResponse<BorrowData>> borrow(@Body BorrowData.Create body);
    @GET("borrows")
    Call<ApiResponse<BorrowData.Page>> borrows(@Query("role") String role, @Query("status") String status,
            @Query("page") int page, @Query("size") int size);
    /** v0.7：keyword 匹配标题、交接点、对方昵称或订单号，为 null 时不筛选。 */
    @GET("borrows")
    Call<ApiResponse<BorrowData.Page>> searchBorrows(@Query("role") String role, @Query("status") String status,
            @Query("keyword") String keyword, @Query("page") int page, @Query("size") int size);
    @DELETE("borrows/{id}")
    Call<ApiResponse<BorrowData>> deleteBorrow(@Path("id") long id);
    @GET("borrows/{id}")
    Call<ApiResponse<BorrowData>> borrow(@Path("id") long id);
    @GET("borrows/{id}/logs")
    Call<ApiResponse<java.util.List<BorrowData.Log>>> borrowLogs(@Path("id") long id);
    @POST("borrows/{id}/{action}")
    Call<ApiResponse<BorrowData>> borrowAction(@Path("id") long id, @Path("action") String action, @Body BorrowData.Action body);
    @GET("hello")
    Call<ApiResponse<HelloData>> hello();
    @POST("auth/register")
    Call<ApiResponse<AuthData>> register(@Body AuthData.Register request);
    @POST("auth/login")
    Call<ApiResponse<AuthData>> login(@Body AuthData.Login request);
    @POST("auth/recovery/question")
    Call<ApiResponse<AuthData.RecoveryQuestion>> recoveryQuestion(@Body AuthData.RecoveryLookup request);
    @POST("auth/recovery/reset")
    Call<ApiResponse<AuthData>> resetPassword(@Body AuthData.RecoveryReset request);
    @PUT("users/me/security")
    Call<ApiResponse<AuthData.User>> updateSecurity(@Body AuthData.Security request);
    @GET("users/me")
    Call<ApiResponse<AuthData.User>> me();
    @PUT("users/me")
    Call<ApiResponse<AuthData.User>> updateMe(@Body AuthData.Profile request);
    /** v0.8：他人的公开资料，游客可看。 */
    @GET("users/{id}")
    Call<ApiResponse<AuthData.PublicProfile>> user(@Path("id") long id);
    /** v0.8：他人发布且未下架的物品。 */
    @GET("users/{id}/items")
    Call<ApiResponse<ItemData.Page>> userItems(@Path("id") long id, @Query("page") int page, @Query("size") int size);
    @GET("items/{id}")
    Call<ApiResponse<ItemData>> item(@Path("id") long id);
    @POST("items")
    Call<ApiResponse<ItemData>> publish(@Body ItemData.Write request);
    @PUT("items/{id}")
    Call<ApiResponse<ItemData>> edit(@Path("id") long id, @Body ItemData.Write request);
    @POST("items/{id}/offline")
    Call<ApiResponse<ItemData>> offline(@Path("id") long id);
    @GET("users/me/items")
    Call<ApiResponse<ItemData.Page>> mine(@Query("page") int page, @Query("size") int size);
    @POST("conversations")
    Call<ApiResponse<ChatData.Conversation>> openConversation(@Body ChatData.Open body);
    @GET("conversations")
    Call<ApiResponse<ChatData.Page>> conversations(@Query("page") int page, @Query("size") int size);
    @GET("conversations/{id}/messages")
    Call<ApiResponse<java.util.List<ChatData.Message>>> messages(@Path("id") long conversationId,
            @Query("beforeId") Long beforeId, @Query("afterId") Long afterId, @Query("limit") int limit);
    @POST("conversations/{id}/messages")
    Call<ApiResponse<ChatData.Message>> sendMessage(@Path("id") long conversationId, @Body ChatData.Send body);
    @GET("conversations/unread")
    Call<ApiResponse<ChatData.Unread>> unreadTotal();
    @POST("conversations/{id}/read")
    Call<ApiResponse<ChatData.Unread>> readConversation(@Path("id") long conversationId);
    @Multipart
    @POST("chat-files")
    Call<ApiResponse<ChatData.FileUploaded>> uploadChatFile(@Part MultipartBody.Part file);
    @Multipart
    @POST("images")
    Call<ApiResponse<ItemData.Uploaded>> upload(@Part MultipartBody.Part file);
}
