package com.hiking.gymsaas.account.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.hiking.gymsaas.account.model.entity.AdminUser;
import com.hiking.gymsaas.account.model.entity.CustomerUser;
import com.hiking.gymsaas.account.model.entity.Merchant;
import org.apache.ibatis.annotations.*;

// Authentication precedes tenant context; every lookup below binds a verified identity or login credential.
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface IdentityMapper {
    String ADMIN_COLUMNS = "id, merchant_id, username, password_hash, role, permissions, status, token_version, store_scope";
    String CUSTOMER_COLUMNS = "id, nickname, phone_verified_at, status, token_version";

    @Select("SELECT " + ADMIN_COLUMNS + " FROM admin_user WHERE username = #{username}")
    @Results(id = "adminIdentity", value = {@Result(column="store_scope",property="storeScope",typeHandler=com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler.class),
            @Result(column = "permissions", property = "permissions",
            typeHandler = com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler.class)})
    AdminUser adminByUsername(String username);

    @Select("SELECT " + ADMIN_COLUMNS + " FROM admin_user WHERE id = #{id}")
    @ResultMap("adminIdentity")
    AdminUser admin(long id);

    @Select("SELECT " + ADMIN_COLUMNS + " FROM admin_user WHERE id = #{id} FOR UPDATE")
    @ResultMap("adminIdentity")
    AdminUser lockAdmin(long id);

    @Select("SELECT " + CUSTOMER_COLUMNS + " FROM customer_user WHERE id = #{id}")
    CustomerUser customer(long id);

    @Select("SELECT " + CUSTOMER_COLUMNS + ", wx_app_id, phone_ciphertext, avatar_data, profile_skipped FROM customer_user WHERE id = #{id}")
    CustomerUser customerProfile(long id);

    @Select("SELECT " + CUSTOMER_COLUMNS + " FROM customer_user WHERE id = #{id} FOR UPDATE")
    CustomerUser lockCustomer(long id);

    @Select("SELECT " + CUSTOMER_COLUMNS + " FROM customer_user WHERE wx_app_id = #{appId} AND openid = #{openid}")
    CustomerUser customerByWechat(@Param("appId") String appId, @Param("openid") String openid);

    @Insert("INSERT INTO customer_user(wx_app_id, openid) VALUES(#{appId}, #{openid})")
    int createCustomer(@Param("appId") String appId, @Param("openid") String openid);

    @Select("SELECT id, name, status FROM merchant WHERE id = #{id}")
    Merchant merchant(long id);

    @Select("SELECT id, name, status FROM merchant WHERE id = #{id} FOR KEY SHARE")
    Merchant lockMerchant(long id);

    @Update("UPDATE admin_user SET token_version = token_version + 1 WHERE id = #{id} AND token_version = #{version} AND status = 'ACTIVE'")
    int logoutAdmin(@Param("id") long id, @Param("version") long version);

    @Update("UPDATE customer_user SET token_version = token_version + 1 WHERE id = #{id} AND token_version = #{version} AND status = 'ACTIVE'")
    int logoutCustomer(@Param("id") long id, @Param("version") long version);

    @Update("UPDATE customer_user SET nickname = COALESCE(#{nickname,jdbcType=VARCHAR}, nickname), "
            + "avatar_data = COALESCE(#{avatar,jdbcType=VARCHAR}, avatar_data), profile_skipped = #{skip} WHERE id = #{id}")
    void updateProfile(@Param("id") long id, @Param("nickname") String nickname,
                       @Param("avatar") String avatar, @Param("skip") boolean skip);

    @Update("UPDATE customer_user SET nickname = #{nickname} WHERE id = #{id}")
    void renameCustomer(@Param("id") long id, @Param("nickname") String nickname);

    @Update("UPDATE customer_user SET phone_ciphertext = #{ciphertext,jdbcType=VARCHAR}, "
            + "phone_verified_at = CASE WHEN CAST(#{ciphertext,jdbcType=VARCHAR} AS text) IS NULL THEN NULL ELSE LOCALTIMESTAMP(3) END WHERE id = #{id}")
    void setCustomerPhone(@Param("id") long id, @Param("ciphertext") String ciphertext);

    /** §20.2 手机号登录：按不可逆 HMAC 查找既有主体，不按号段猜测。 */
    @Select("SELECT " + CUSTOMER_COLUMNS + " FROM customer_user WHERE phone_lookup_hmac = #{hmac}")
    CustomerUser customerByPhoneHmac(@Param("hmac") byte[] hmac);

    /** 新手机号创建纯手机号主体；wx_app_id/openid 为空，不自动合并微信账号。 */
    @Insert("INSERT INTO customer_user(phone_lookup_hmac, phone_verified_at) VALUES(#{hmac}, LOCALTIMESTAMP(3))")
    int createPhoneCustomer(@Param("hmac") byte[] hmac);

    /** §2.7 绑定/解绑同步维护登录索引；解绑传 null 清除。 */
    @Update("UPDATE customer_user SET phone_lookup_hmac = #{hmac,jdbcType=BINARY} WHERE id = #{id}")
    void setCustomerPhoneLookup(@Param("id") long id, @Param("hmac") byte[] hmac);

    @Update("UPDATE admin_user SET password_hash = #{hash}, token_version = token_version + 1 WHERE id = #{id}")
    void changePassword(@Param("id") long id, @Param("hash") String hash);

    // The reserved DEV principal scopes local one-time codes across all fixture accounts.
    @Insert("INSERT INTO api_request(principal_type,principal_id,operation,idempotency_key,request_hash,http_status) "
            + "VALUES('DEV',0,'localPhoneCode',#{digest},#{digest},200)")
    void consumeLocalPhoneCode(@Param("digest") String digest);
}
