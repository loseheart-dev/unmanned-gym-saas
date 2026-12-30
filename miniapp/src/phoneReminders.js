import {base,localMember,request,token} from './api'
import {reminderManager} from './reminders.mjs'

export const phoneReminders=reminderManager({
  base,token,request,storage:uni,wxApi:localMember||typeof wx==='undefined'?null:wx
})
