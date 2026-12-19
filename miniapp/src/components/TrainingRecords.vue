<script setup>
import {computed,ref} from 'vue'
import {dateKey} from '../time.mjs'
import {duration,trainingRecords} from '../history.mjs'
import RecordFilter from './RecordFilter.vue'
import RecordRow from './RecordRow.vue'
const props=defineProps({visits:Array,stores:Array,busy:Boolean,error:String})
defineEmits(['open','book'])
const month=ref(dateKey().slice(0,7)),store=ref(''),selected=ref(0)
const stats=computed(()=>trainingRecords(props.visits,props.stores,month.value,store.value))
const entries=computed(()=>stats.value.rows.filter(r=>!selected.value||r.day===selected.value))
const focus=computed(()=>stats.value.days[selected.value-1])
function toggle(day){
  selected.value=selected.value===day?0:day
}
</script>
<template>
  <view class="training-records">
    <RecordFilter :month="month" :selected="store" :places="stats.places" all="全部门店"
      @month="month=$event;selected=0" @place="store=$event;selected=0"/>
    <template v-if="!error&&(!busy||visits.length)">
      <view class="training-label">累计训练时长</view>
      <view class="training-time" v-if="stats.total>0&&stats.total<60000">{{Math.max(1,Math.floor(stats.total/1000))}}<text class="time-unit">秒</text></view>
      <view class="training-time" v-else><template v-if="stats.hours">{{stats.hours}}<text class="time-unit">小时</text></template>{{stats.minutes}}<text class="time-unit">分钟</text></view>
      <view class="training-summary">到店 {{stats.count}} 次　·　活跃 {{stats.activeDays}} 天</view>
      <view class="training-chart">
        <view v-for="d in stats.days" :key="d.day" class="day-hit" :class="{dimmed:selected&&selected!==d.day,chosen:selected===d.day}"
          role="button" :aria-label="d.label" :aria-pressed="selected===d.day" @tap="toggle(d.day)">
          <view class="day-column" :class="{trained:d.count}" :style="{height:d.height+'px'}"/>
        </view>
      </view>
      <view class="chart-axis"><text v-for="d in [1,8,15,22,stats.days.length]" :key="d">{{d}} 日</text></view>
      <view class="training-heading">
        <text>{{selected?selected+' 日':'训练明细'}}</text>
        <view v-if="focus" class="clear-day" role="button" @tap="selected=0">{{duration(focus.ms)}}　查看全部</view>
      </view>
      <RecordRow v-for="(r,i) in entries" :key="r.id" :first="i===0" :day="r.date" :week="r.week" :title="r.name"
        :subtitle="r.period+(r.state&&r.ms!=null?' · '+r.state:'')" :amount="r.amount"
        :unit="r.unit" :highlight="r.ms==null" link @select="$emit('open',r.visit)"/>
      <view v-if="!entries.length" class="training-empty">
        {{selected?'当天暂无训练记录':'本月暂无训练记录'}}
        <view v-if="!visits.length" role="button" class="clear-day" @tap="$emit('book')">去预约</view>
      </view>
    </template>
  </view>
</template>
<style scoped>
.training-label{color:#bdbdc5;line-height:1.65}
.training-time{font-size:38px;font-weight:600;letter-spacing:-1.4px;margin:1px 0}
.time-unit{font-size:16px;letter-spacing:0;margin:0 8px 0 4px}
.training-summary{font-size:13px;line-height:21.68px;color:#aaaab2}
.training-chart{display:flex;height:62px;margin:17px -2px 6px}
.day-hit{flex:1;min-width:0;display:flex;align-items:flex-end;padding:0 2px}
.day-column{width:100%;border-radius:3px;background:#333338}
.trained{background:#ff895e}
.dimmed{opacity:.4}
.chosen{background:#ffffff12;border-radius:4px}
.chosen .day-column{background:#ffc09e}
.chart-axis,.training-heading{display:flex;align-items:center;justify-content:space-between}
.chart-axis{font-size:11px;color:#97979e}
.training-heading{margin-top:20px;padding:19px 0 4px;border-top:1px solid #2a2a2f;font-size:16px;font-weight:550}
.clear-day{font-size:14px;color:#ff9066;padding:10px 0;margin:-10px 0;font-weight:400}
.training-empty{margin-top:28px;text-align:center;color:#aaaab2}
.training-empty .clear-day{margin-top:5px}
</style>
