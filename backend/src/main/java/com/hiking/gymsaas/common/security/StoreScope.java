package com.hiking.gymsaas.common.security;

import com.baomidou.mybatisplus.core.toolkit.PluginUtils;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.hiking.gymsaas.common.exception.*;
import java.sql.Connection;
import java.util.Locale;
import java.util.stream.Collectors;
import net.sf.jsqlparser.expression.*;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Table;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.*;
import org.apache.ibatis.session.*;
import org.springframework.security.core.context.SecurityContextHolder;

/** 独立于租户插件。手工绑定 merchant_id 的查询同样必须隔离门店，且先于分页和聚合。 */
public final class StoreScope extends TenantLineInnerInterceptor {
    public StoreScope() {
        super(new TenantLineHandler() {
            public Expression getTenantId() { return new LongValue(CurrentIdentity.merchantId()); }
        });
    }

    private boolean limited() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Identity i && i.storeIds()!=null;
    }

    public static String stores(String column) {
        var ids = CurrentIdentity.admin().storeIds();
        if (ids == null) return "1=1";
        if (ids.isEmpty()) return "1=0";
        return column+" IN ("+ids.stream().map(String::valueOf).collect(Collectors.joining(","))+")";
    }

    public static void check(Long id) {
        var scope = CurrentIdentity.admin().storeIds();
        if (scope!=null && (id==null || !scope.contains(id))) throw new BusinessException(ErrorCode.NOT_FOUND);
    }

    @Override
    public void beforeQuery(Executor executor, MappedStatement ms, Object param, RowBounds rows,
                            ResultHandler handler, BoundSql sql) {
        if (limited()) PluginUtils.mpBoundSql(sql).sql(parserSingle(sql.getSql(),null));
    }

    @Override
    public void beforePrepare(StatementHandler handler, Connection connection, Integer timeout) {
        if (!limited()) return;
        var statement = PluginUtils.mpStatementHandler(handler);
        var type = statement.mappedStatement().getSqlCommandType();
        if (type==SqlCommandType.UPDATE || type==SqlCommandType.DELETE) {
            var sql=statement.mPBoundSql();
            sql.sql(parserMulti(sql.sql(),null));
        }
    }

    @Override
    public Expression buildTableExpression(Table table, Expression where, String segment) {
        String name=table.getName().replace("`","").toLowerCase(Locale.ROOT);
        String alias=(table.getAlias()==null?table.getName():table.getAlias().getName())+".";
        String filter = switch(name) {
            case "store" -> stores(alias+"id");
            case "booking_order","review_task","store_slot","visit_session","visit_order","visit_settlement",
                 "settlement_revision","device","device_operation","device_person","device_event",
                 "access_credential","credential_window","member_message" -> stores(alias+"store_id");
            case "payment_record" -> "("+alias+"order_id IN (SELECT id FROM booking_order WHERE "+stores("store_id")
                    +") OR "+alias+"visit_id IN (SELECT id FROM visit_session WHERE "+stores("store_id")+"))";
            case "merchant_customer","customer_user" -> alias+(name.equals("customer_user")?"id":"user_id")
                    +" IN (SELECT user_id FROM booking_order WHERE "+stores("store_id")+")";
            // 商家级别的购卡权益、审计和信用没有可安全拆分的门店归属。
            case "business_event","card_ledger","member_card","credit_event","face_profile" -> "1=0";
            default -> null;
        };
        if (filter==null) return null;
        try { return CCJSqlParserUtil.parseCondExpression(filter); }
        catch (net.sf.jsqlparser.JSQLParserException ex) { throw new BusinessException(ErrorCode.FORBIDDEN); }
    }
}
