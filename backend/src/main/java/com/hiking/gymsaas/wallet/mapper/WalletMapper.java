package com.hiking.gymsaas.wallet.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.hiking.gymsaas.wallet.model.entity.WalletAccountRow;
import com.hiking.gymsaas.wallet.model.entity.WalletLedgerRow;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 钱包读写：显式忽略租户改写；余额行锁保证并发扣款不超支。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface WalletMapper {

    @Select("SELECT user_id, balance_cent, created_at, updated_at FROM wallet_account WHERE user_id = #{userId}")
    WalletAccountRow account(long userId);

    @Select("SELECT user_id, balance_cent, created_at, updated_at FROM wallet_account WHERE user_id = #{userId} FOR UPDATE")
    WalletAccountRow lockAccount(long userId);

    @Insert("INSERT INTO wallet_account(user_id, balance_cent) VALUES(#{userId}, #{balanceCent})")
    int insertAccount(@Param("userId") long userId, @Param("balanceCent") long balanceCent);

    @Update("UPDATE wallet_account SET balance_cent = #{balanceCent} WHERE user_id = #{userId}")
    int updateBalance(@Param("userId") long userId, @Param("balanceCent") long balanceCent);

    @Insert("INSERT INTO wallet_ledger(user_id, kind, delta_cent, balance_after_cent, payment_record_id, "
            + "order_id, business_key, created_at) VALUES(#{userId}, #{kind}, #{deltaCent}, #{balanceAfterCent}, "
            + "#{paymentRecordId,jdbcType=BIGINT}, #{orderId,jdbcType=BIGINT}, #{businessKey}, #{createdAt})")
    int insertLedger(@Param("userId") long userId, @Param("kind") String kind,
                     @Param("deltaCent") long deltaCent, @Param("balanceAfterCent") long balanceAfterCent,
                     @Param("paymentRecordId") Long paymentRecordId, @Param("orderId") Long orderId,
                     @Param("businessKey") String businessKey, @Param("createdAt") LocalDateTime createdAt);

    @Select("SELECT MAX(created_at) FROM wallet_ledger WHERE user_id = #{userId} AND created_at < #{asOf}")
    LocalDateTime lastMovementAt(@Param("userId") long userId, @Param("asOf") LocalDateTime asOf);

    @Select("SELECT COUNT(*) FROM wallet_ledger WHERE user_id = #{userId} "
            + "AND created_at >= #{since} AND created_at < #{asOf}")
    long movementCount(@Param("userId") long userId, @Param("since") LocalDateTime since,
                       @Param("asOf") LocalDateTime asOf);

    @Select("SELECT id, kind, delta_cent, balance_after_cent, payment_record_id, order_id, created_at "
            + "FROM wallet_ledger WHERE user_id = #{userId} AND created_at >= #{from} AND created_at < #{to} "
            + "ORDER BY created_at DESC, id DESC LIMIT #{limit} OFFSET #{offset}")
    List<WalletLedgerRow> ledgerPage(@Param("userId") long userId, @Param("from") LocalDateTime from,
                                            @Param("to") LocalDateTime to, @Param("limit") long limit,
                                            @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM wallet_ledger WHERE user_id = #{userId} "
            + "AND created_at >= #{from} AND created_at < #{to}")
    long ledgerCount(@Param("userId") long userId, @Param("from") LocalDateTime from,
                     @Param("to") LocalDateTime to);

    @Select("SELECT LOCALTIMESTAMP(3)")
    LocalDateTime now();

}
