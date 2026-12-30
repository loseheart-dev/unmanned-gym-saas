package com.hiking.gymsaas.maintenance.service.impl;

import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import com.hiking.gymsaas.booking.service.OrderRules;
import com.hiking.gymsaas.card.model.entity.CardProduct;
import com.hiking.gymsaas.card.service.CardRules;
import com.hiking.gymsaas.common.exception.*;
import com.hiking.gymsaas.common.util.UtcTimes;
import com.hiking.gymsaas.maintenance.model.dto.Generate;
import com.hiking.gymsaas.maintenance.model.vo.Generation.Day;
import com.hiking.gymsaas.store.model.entity.Store;
import com.hiking.gymsaas.store.service.StoreRulePlanner;
import com.hiking.gymsaas.store.service.StoreRules;
import com.hiking.gymsaas.visit.service.VisitRules;
import java.time.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("!bootstrap")
class HistoryPlanner {
    record Slot(long id, LocalDateTime start, int capacity, long price, int occupied) {}
    record Sale(int member, long product, String type, Integer count, int days, long amount,
                LocalDateTime bought, Map<String,Object> snapshot) {}
    record Row(int seq, int member, String nickname, Slot slot, LocalDateTime booked, LocalDateTime deadline,
               String state, long base, boolean card, LocalDateTime arrival, LocalDateTime departure,
               long billed, long refund, int minutes, long overtime) {}
    record Plan(List<Day> days, List<Row> rows, Collection<Sale> sales, Map<String,Object> rules,
                List<Slot> inventory, List<Map<String,Object>> products) {}

    private final JdbcTemplate db;
    HistoryPlanner(JdbcTemplate db) { this.db=db; }

    private Store load(long merchant, long store, boolean lock) {
        var result=db.query("""
            SELECT id,name,open_time,close_time,is_24h,ends_next_day,capacity,slot_price_cent,
                   overtime_price_cent,overtime_cap_cent,created_at
            FROM store WHERE merchant_id=? AND id=? AND status='OPEN'
            """+(lock?" FOR UPDATE":""),(r,i)->{
                var s=new Store();
                s.setId(r.getLong(1)); s.setName(r.getString(2)); s.setOpenTime(r.getTime(3).toLocalTime());
                s.setCloseTime(r.getTime(4).toLocalTime()); s.setIs24h(r.getBoolean(5)); s.setEndsNextDay(r.getBoolean(6));
                s.setCapacity(r.getInt(7)); s.setSlotPriceCent(r.getLong(8)); s.setOvertimePriceCent(r.getLong(9));
                s.setOvertimeCapCent(r.getLong(10)); s.setCreatedAt(r.getObject(11,LocalDateTime.class));
                return s;
            },merchant,store);
        if(result.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND);
        return result.getFirst();
    }

    Plan plan(long merchant, Generate input, LocalDateTime cutoff, boolean lock) {
        var store=load(merchant,input.storeId(),lock);
        long sid=input.storeId();
        String name=db.queryForObject("SELECT name FROM merchant WHERE id=?",String.class,merchant);
        var products=db.query("""
            SELECT id,name,card_type,total_count,price_cent,created_at FROM card_product
            WHERE merchant_id=? AND status='ON_SALE' AND price_cent>0 ORDER BY id
            """+(lock?" FOR SHARE":""),(r,i)->{
                var p=new CardProduct();
                p.setId(r.getLong(1)); p.setName(r.getString(2)); p.setCardType(r.getString(3));
                p.setTotalCount(r.getObject(4,Integer.class)); p.setPriceCent(r.getLong(5));
                p.setCreatedAt(r.getObject(6,LocalDateTime.class));
                return p;
            },merchant);
        var from=StoreRules.businessDayStartUtc(input.startDate());
        var until=StoreRules.businessDayStartUtc(input.endDate().plusDays(1));
        Map<LocalDate,Integer> counts=new HashMap<>();
        db.query("""
            SELECT (created_at+interval '8 hours')::date,count(*) FROM booking_order
            WHERE merchant_id=? AND store_id=? AND created_at>=? AND created_at<? GROUP BY 1
            """,r->{counts.put(r.getObject(1,LocalDate.class),r.getInt(2));},merchant,sid,from,until);
        NavigableMap<LocalDateTime,Slot> existing=new TreeMap<>();
        db.query("""
            SELECT s.id,s.start_at,s.capacity,s.price_cent,s.reserved_count,s.status,s.closed_by_rule,
              (SELECT count(*) FROM booking_order b WHERE b.merchant_id=s.merchant_id AND b.slot_id=s.id) AS used
            FROM store_slot s WHERE s.merchant_id=? AND s.store_id=? AND s.end_at>? AND s.start_at<?
            ORDER BY s.start_at
            """+(lock?" FOR UPDATE OF s":""),r->{
                var start=r.getObject(2,LocalDateTime.class);
                boolean open=r.getString(6).equals("OPEN") && !r.getBoolean(7);
                existing.put(start,new Slot(r.getLong(1),start,open?r.getInt(3):0,r.getLong(4),
                        Math.max(r.getInt(5),r.getInt(8))));
            },merchant,sid,from,until);
        var rows=new ArrayList<Row>();
        var days=new ArrayList<Day>();
        var inventory=new ArrayList<Slot>();
        var sales=new TreeMap<Integer,Sale>();
        var debits=new HashMap<Integer,Integer>();
        int members=0;
        for(var day=input.startDate();!day.isAfter(input.endDate());day=day.plusDays(1)) {
            var rng=new SplittableRandom(input.seed() ^ (sid*1000000007L) ^ day.toEpochDay());
            int target=Math.clamp(Math.round(input.dailyOrders()*(day.getDayOfWeek().getValue()>=6?1.22:0.91)
                    *rng.nextDouble(.93,1.07)),1,500);
            int have=counts.getOrDefault(day,0);
            var slots=new ArrayList<Slot>();
            var dayStart=StoreRules.businessDayStartUtc(day);
            for(var origin:List.of(day.minusDays(1),day)) {
                for(var hour:StoreRulePlanner.starts(store.getOpenTime(),store.getCloseTime(),store.getIs24h(),store.getEndsNextDay(),origin)){
                    if(!hour.toLocalDate().equals(day)) continue;
                    var time=hour.atZone(UtcTimes.BUSINESS_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
                    // Keep booking, payment and settlement on the same reporting day.
                    if(time.isBefore(dayStart.plusMinutes(30)) || time.minusMinutes(30).isBefore(store.getCreatedAt())
                       || time.plusMinutes(76).isAfter(cutoff) || time.plusMinutes(76).isAfter(dayStart.plusDays(1))) continue;
                    var other=existing.higherKey(time.minusHours(1));
                    if(other!=null && other.isBefore(time.plusHours(1)) && !other.equals(time)) continue;
                    if(!existing.subMap(time,false,time.plusHours(1),false).isEmpty()) continue;
                    var slot=existing.getOrDefault(time,new Slot(0,time,store.getCapacity(),store.getSlotPriceCent(),0));
                    if(slot.capacity()>slot.occupied() && slot.price()>0) slots.add(slot);
                }
            }
            inventory.addAll(slots);
            var selected=select(slots,target-have,rng);
            int prior=members,visits=0,cancel=0,noShow=0,over=0,payments=0,cardOrders=0,cardSales=0;
            long receipts=0,refunds=0,cardReceipts=0;
            // One reservation per member per day also excludes overlaps around overtime.
            var available=new ArrayList<Integer>();
            for(int i=1;i<=prior;i++) available.add(i);
            for(var slot:selected) {
                int member;
                if(available.isEmpty() || rng.nextDouble()<.065) member=++members;
                else member=available.remove(rng.nextInt(available.size()));
                var start=slot.start();
                var booked=start.minusMinutes(rng.nextInt(9,26));
                int roll=rng.nextInt(100);
                String state=roll<6?"CANCELLED":roll<9?"NO_SHOW":"FINISHED";
                boolean finished=state.equals("FINISHED");
                if(state.equals("NO_SHOW")) {noShow++; if(member<=prior) member=++members;}
                if(state.equals("CANCELLED")) cancel++;
                var sale=sales.get(member);
                if(finished && sale==null && rng.nextDouble()<.055 && !products.isEmpty()){
                    var p=products.get(rng.nextInt(products.size()));
                    if(!p.getCreatedAt().isAfter(booked.minusMinutes(2))){
                        sale=new Sale(member,p.getId(),p.getCardType(),p.getTotalCount(),CardRules.validDays(p.getCardType()),
                            p.getPriceCent(),booked.minusMinutes(2),CardRules.productSnapshot(p));
                        sales.put(member,sale);cardSales++;cardReceipts+=sale.amount();payments++;
                    }
                }
                boolean card=finished && sale!=null && start.plusHours(1).isBefore(sale.bought().plusDays(sale.days()))
                     && (sale.count()==null || debits.getOrDefault(member,0)<sale.count());
                if(card){debits.merge(member,1,Integer::sum);cardOrders++;}
                long base=card?0:slot.price();
                long refund=state.equals("CANCELLED")?base:0;
                int minutes=0;
                long overtime=0,billed=0;
                LocalDateTime entry=null,exit=null;
                if(finished){
                    visits++;
                    entry=start.plusMinutes(rng.nextInt(0,7));
                    minutes=rng.nextDouble()<.105?rng.nextInt(1,15):0;
                    if(minutes>0) over++;
                    exit=minutes>0?start.plusMinutes(60+minutes):start.plusMinutes(rng.nextInt(38,61));
                    overtime=VisitRules.overtime(minutes,store.getOvertimePriceCent(),store.getOvertimeCapCent()).amountCent();
                    if(!card){
                        var order=new BookingOrder();
                        order.setId(0L);order.setStartAt(start);order.setEndAt(start.plusHours(1));order.setBaseAmountCent(base);
                        var charge=VisitRules.baseCharge(order,entry,exit,"ACTUAL_MINUTE_V1");
                        billed=charge.billedMinutes(); refund=charge.refundCent();
                    }
                }
                payments+=(base>0?1:0)+(refund>0?1:0)+(overtime>0?1:0);
                receipts+=base+overtime; refunds+=refund;
                rows.add(new Row(rows.size()+1,member,nickname(member,input.seed()^sid),slot,booked,
                    OrderRules.payDeadline(booked,start),state,base,card,entry,exit,billed,refund,minutes,overtime));
            }
            int n=selected.size();
            days.add(new Day(day,target,have,n,Math.min(have,target),Math.max(0,target-have-n),members-prior,
                visits,cancel,noShow,over,cardSales,cardOrders,payments,receipts+cardReceipts,refunds,
                receipts+cardReceipts-refunds,cardReceipts,receipts-refunds));
        }
        return new Plan(days,rows,sales.values(),OrderRules.ruleSnapshot(store,name),inventory,
                products.stream().map(CardRules::productSnapshot).toList());
    }

    private static List<Slot> select(List<Slot> slots,int count,SplittableRandom rng){
        var result=new ArrayList<Slot>();
        int[] used=new int[slots.size()];
        double[] weights=new double[slots.size()];
        for(int i=0;i<slots.size();i++){
            int h=slots.get(i).start().plusHours(8).getHour();
            weights[i]=(h>=7 && h<9 || h>=17 && h<21)?6:h<6?.08:h>=11 && h<14?2:1;
        }
        while(result.size()<count){
            double sum=Arrays.stream(weights).sum();
            if(sum<=0) break;
            double pick=rng.nextDouble(sum);
            for(int i=0;i<slots.size();i++){
                pick-=weights[i];
                if(pick>=0) continue;
                Slot s=slots.get(i);
                result.add(s);
                if(++used[i]+s.occupied()>=s.capacity()) weights[i]=0;
                break;
            }
        }
        result.sort(Comparator.comparing(Slot::start));
        return result;
    }

    private static String nickname(int member,long salt){
        var r=new SplittableRandom(salt+member*7919L);
        String names="林李许张陈周杨方刘吴徐韩郑孙江陆唐何沈宋高叶秦谢程马顾胡";
        String[] given="子悦 佳宁 予安 书言 明远 清禾 可心 启航 星然 云帆 嘉乐 以宁 夏天 晨曦 宇航 语桐 晓凡 之舟 一诺 雨晴 奕辰 嘉怡 思源 远山 小满 木木 安然 海风 凌云 知夏".split(" ");
        return names.charAt(r.nextInt(names.length()))+given[r.nextInt(given.length)];
    }
}
