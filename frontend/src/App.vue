<script setup>
import { computed, nextTick, onMounted, ref } from 'vue'
import { request } from './api.js'

const demoAccounts = [
  { id: 'patient1', label: '患者一 · patient1' },
  { id: 'patient2', label: '患者二 · patient2' },
  { id: 'doctor1', label: '医生一 · doctor1' },
  { id: 'doctor2', label: '医生二 · doctor2' },
  { id: 'admin', label: '管理员 · admin' },
]

const roleCopy = {
  DOCTOR: { title: '医生随访台', description: '安排下次随访，查看患者反馈并完成复核。', queue: '我负责的随访' },
  PATIENT: { title: '我的随访', description: '查看随访安排，提交反馈后等待医生复核。', queue: '我的随访安排' },
  ADMIN: { title: '随访管理台', description: '查看演示环境的随访进度和操作记录。', queue: '全部随访' },
}

const statuses = [
  { key: 'SCHEDULED', label: '待反馈', color: 'scheduled' },
  { key: 'SUBMITTED', label: '待复核', color: 'submitted' },
  { key: 'COMPLETED', label: '已完成', color: 'completed' },
]

const eventLabels = {
  CREATED: '安排随访',
  SUBMITTED: '患者提交反馈',
  COMPLETED: '医生完成复核',
}

const account = ref('doctor1')
const identity = ref(null)
const queue = ref([])
const patients = ref([])
const filter = ref('ALL')
const selectedId = ref(null)
const detail = ref(null)
const loading = ref(false)
const detailLoading = ref(false)
const saving = ref(false)
const pageError = ref('')
const detailError = ref('')
const actionError = ref('')
const planError = ref('')
const feedback = ref('')
const note = ref('')
const plan = ref({ patientId: '', dueDate: '', topic: '' })
const planDialog = ref(null)
const detailHeading = ref(null)

let accountGeneration = 0
let detailGeneration = 0

const isDoctor = computed(() => identity.value?.role === 'DOCTOR')
const isPatient = computed(() => identity.value?.role === 'PATIENT')
const workspace = computed(() => roleCopy[identity.value?.role] || {
  title: '随访工作台', description: '加载演示身份与随访进度。', queue: '随访队列',
})
const statusCounts = computed(() => Object.fromEntries(statuses.map(status => [
  status.key, queue.value.filter(item => item.status === status.key).length,
])))
const visibleQueue = computed(() => queue.value
  .filter(item => filter.value === 'ALL' || item.status === filter.value)
  .sort((left, right) => String(left.dueDate).localeCompare(String(right.dueDate)) || left.id - right.id))
const selectedTask = computed(() => detail.value || queue.value.find(item => item.id === selectedId.value))
const noteAction = computed(() => {
  if (isPatient.value && detail.value?.status === 'SCHEDULED') {
    return { route: 'submit', label: '提交反馈', success: '反馈已提交，等待医生复核。' }
  }
  if (isDoctor.value && detail.value?.status === 'SUBMITTED') {
    return { route: 'complete', label: '完成复核', success: '随访已完成，操作已写入时间线。' }
  }
  return null
})

function statusInfo(key) {
  return statuses.find(status => status.key === key) || { label: key, color: 'unknown' }
}

function shortDate(value) {
  if (!value) return '待确定'
  const [year, month, day] = value.split('-')
  return `${year} 年 ${Number(month)} 月 ${Number(day)} 日`
}

function eventTime(value) {
  const date = new Date(value)
  return Number.isNaN(date.valueOf())
    ? value
    : new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' }).format(date)
}

function replaceRow(item) {
  queue.value = queue.value.filter(row => row.id !== item.id).concat(item)
}

async function refreshAccount() {
  const generation = ++accountGeneration
  const username = account.value
  if (planDialog.value?.open) planDialog.value.close()
  identity.value = null
  queue.value = []
  patients.value = []
  selectedId.value = null
  detail.value = null
  filter.value = 'ALL'
  note.value = ''
  pageError.value = ''
  detailError.value = ''
  actionError.value = ''
  feedback.value = ''
  saving.value = false
  detailLoading.value = false
  loading.value = true
  try {
    const [user, items] = await Promise.all([
      request(username, '/me'),
      request(username, '/follow-ups'),
    ])
    const eligiblePatients = user.role === 'DOCTOR' ? await request(username, '/patients') : []
    if (generation !== accountGeneration) return
    identity.value = user
    queue.value = items
    patients.value = eligiblePatients
    const id = visibleQueue.value[0]?.id
    if (id != null) void loadDetail(id)
  } catch (error) {
    if (generation === accountGeneration) pageError.value = error.message
  } finally {
    if (generation === accountGeneration) loading.value = false
  }
}

async function loadDetail(id, { moveFocus = false } = {}) {
  const generation = accountGeneration
  const requestNumber = ++detailGeneration
  if (id !== selectedId.value) {
    note.value = ''
    detail.value = null
    actionError.value = ''
  }
  selectedId.value = id
  detailLoading.value = true
  detailError.value = ''
  try {
    const item = await request(account.value, `/follow-ups/${id}`)
    if (generation !== accountGeneration || requestNumber !== detailGeneration) return
    detail.value = item
    replaceRow(item)
    if (moveFocus && window.matchMedia('(max-width: 840px)').matches) {
      await nextTick()
      detailHeading.value?.focus()
    }
  } catch (error) {
    if (generation === accountGeneration && requestNumber === detailGeneration) detailError.value = error.message
  } finally {
    if (generation === accountGeneration && requestNumber === detailGeneration) detailLoading.value = false
  }
}

function changeFilter(key) {
  filter.value = key
  if (visibleQueue.value.some(item => item.id === selectedId.value) || saving.value) return
  const id = visibleQueue.value[0]?.id
  if (id != null) {
    void loadDetail(id)
    return
  }
  detailGeneration++
  selectedId.value = null
  detail.value = null
  detailLoading.value = false
  detailError.value = ''
  actionError.value = ''
}

async function saveNote() {
  if (saving.value || !noteAction.value || !detail.value || !note.value.trim()) return
  const generation = accountGeneration
  const action = noteAction.value
  const { id, version } = detail.value
  saving.value = true
  feedback.value = ''
  actionError.value = ''
  try {
    const item = await request(account.value, `/follow-ups/${id}/${action.route}`, {
      payload: { note: note.value.trim(), version },
    })
    if (generation !== accountGeneration) return
    detail.value = item
    replaceRow(item)
    filter.value = 'ALL'
    note.value = ''
    feedback.value = action.success
  } catch (error) {
    if (generation !== accountGeneration) return
    if (error.status === 409) await loadDetail(id)
    if (generation !== accountGeneration) return
    actionError.value = error.status === 409
      ? '这条记录刚刚有更新。当前状态已重新查询，请核对后继续。'
      : error.message
  } finally {
    if (generation === accountGeneration) saving.value = false
  }
}

function openPlan() {
  plan.value = { patientId: patients.value[0]?.id ?? '', dueDate: '', topic: '' }
  planError.value = ''
  planDialog.value?.showModal()
}

async function createPlan() {
  if (saving.value || !plan.value.topic.trim()) return
  const generation = accountGeneration
  saving.value = true
  feedback.value = ''
  planError.value = ''
  try {
    const item = await request(account.value, '/follow-ups', {
      payload: {
        patientId: Number(plan.value.patientId),
        dueDate: plan.value.dueDate,
        topic: plan.value.topic.trim(),
      },
    })
    if (generation !== accountGeneration) return
    replaceRow(item)
    filter.value = 'ALL'
    planDialog.value?.close()
    feedback.value = '随访已安排，患者可以查看并提交反馈。'
    await loadDetail(item.id, { moveFocus: true })
  } catch (error) {
    if (generation === accountGeneration) planError.value = error.message
  } finally {
    if (generation === accountGeneration) saving.value = false
  }
}

onMounted(refreshAccount)
</script>

<template>
  <a class="skip-link" href="#main">跳到随访工作区</a>
  <header class="masthead">
    <div class="masthead-inner">
      <div class="brand">
        <span class="brand-mark" aria-hidden="true"><i></i><i></i><i></i></span>
        <span>随访工作台</span>
        <span class="brand-divider" aria-hidden="true"></span>
        <span class="demo-label">模拟环境</span>
      </div>
      <div class="account">
        <label for="demo-account">演示身份</label>
        <select id="demo-account" v-model="account" @change="refreshAccount">
          <option v-for="demo in demoAccounts" :key="demo.id" :value="demo.id">{{ demo.label }}</option>
        </select>
      </div>
    </div>
  </header>

  <main id="main" tabindex="-1" class="shell">
    <section class="overview" aria-labelledby="page-title">
      <div class="overview-copy">
        <p v-if="identity" class="identity">{{ identity.displayName }}</p>
        <h1 id="page-title">{{ workspace.title }}</h1>
        <p>{{ workspace.description }}</p>
      </div>
      <ol class="stages" aria-label="随访进度">
        <li v-for="stage in statuses" :key="stage.key" :class="stage.color">
          <span class="stage-number">{{ identity ? statusCounts[stage.key] : '—' }}</span>
          <span class="stage-label">{{ stage.label }}</span>
        </li>
      </ol>
    </section>

    <p v-if="pageError" class="notice notice-error" role="alert">
      {{ pageError }}
      <button class="secondary compact" type="button" @click="refreshAccount">重新连接</button>
    </p>
    <p v-if="loading" role="status" class="notice">正在读取随访记录…</p>
    <p v-if="feedback" role="status" class="notice notice-success">{{ feedback }}</p>

    <div v-if="identity" class="workspace">
      <section class="queue-panel" aria-labelledby="queue-title">
        <div class="panel-heading">
          <div>
            <h2 id="queue-title">{{ workspace.queue }}</h2>
            <p>{{ queue.length }} 条随访</p>
          </div>
          <button v-if="isDoctor" class="primary" type="button" :disabled="!patients.length || saving" @click="openPlan">
            <span aria-hidden="true">＋</span> 安排随访
          </button>
        </div>

        <div class="filters" role="group" aria-label="按状态筛选随访">
          <button type="button" :aria-pressed="filter === 'ALL'" :disabled="saving" @click="changeFilter('ALL')">全部</button>
          <button
            v-for="status in statuses"
            :key="status.key"
            type="button"
            :aria-pressed="filter === status.key"
            :disabled="saving"
            @click="changeFilter(status.key)"
          >{{ status.label }}</button>
        </div>

        <ul v-if="visibleQueue.length" class="queue-list">
          <li v-for="item in visibleQueue" :key="item.id">
            <button
              class="queue-row"
              type="button"
              :aria-pressed="item.id === selectedId"
              :disabled="saving"
              @click="loadDetail(item.id, { moveFocus: true })"
            >
              <span class="queue-info">
                <span class="queue-topic">{{ item.topic }}</span>
                <span class="queue-meta">{{ isPatient ? item.doctorName : item.patientName }} <span aria-hidden="true">/</span> {{ shortDate(item.dueDate) }}</span>
              </span>
              <span class="status" :class="statusInfo(item.status).color">{{ statusInfo(item.status).label }}</span>
              <span class="row-arrow" aria-hidden="true">›</span>
            </button>
          </li>
        </ul>
        <div v-else class="empty">
          <p>{{ filter === 'ALL' ? '当前没有随访记录。' : '当前状态下没有随访。' }}</p>
          <button v-if="filter !== 'ALL'" class="secondary compact" type="button" @click="changeFilter('ALL')">查看全部</button>
        </div>
      </section>

      <section class="detail-panel" aria-labelledby="detail-title" :aria-busy="detailLoading">
        <div class="detail-head">
          <div>
            <p v-if="selectedTask" class="record-id">随访记录 #{{ selectedTask.id }}</p>
            <h2 id="detail-title" ref="detailHeading" tabindex="-1">{{ selectedTask?.topic || '随访详情' }}</h2>
          </div>
          <span v-if="selectedTask" class="status" :class="statusInfo(selectedTask.status).color">{{ statusInfo(selectedTask.status).label }}</span>
        </div>
        <div class="detail-body">
          <p v-if="detailLoading" role="status">正在读取随访详情…</p>
          <p v-if="detailError" role="alert" class="inline-error">
            {{ detailError }}
            <button class="secondary compact" type="button" @click="loadDetail(selectedId)">重试</button>
          </p>
          <div v-if="detail && !detailLoading && !detailError">
            <dl class="record-facts">
              <div><dt>患者</dt><dd>{{ detail.patientName }}</dd></div>
              <div><dt>负责人</dt><dd>{{ detail.doctorName }}</dd></div>
              <div><dt>随访日期</dt><dd>{{ shortDate(detail.dueDate) }}</dd></div>
            </dl>

            <section v-if="detail.patientNote || detail.doctorNote" class="record-notes" aria-label="随访内容">
              <div v-if="detail.patientNote">
                <h3>患者反馈</h3>
                <p>{{ detail.patientNote }}</p>
              </div>
              <div v-if="detail.doctorNote">
                <h3>复核记录</h3>
                <p>{{ detail.doctorNote }}</p>
              </div>
            </section>

            <p v-if="actionError" role="alert" class="inline-error">{{ actionError }}</p>
            <form v-if="noteAction" class="note-form" @submit.prevent="saveNote">
              <label for="task-note">{{ isPatient ? '随访反馈' : '复核备注' }}</label>
              <textarea id="task-note" v-model="note" rows="4" maxlength="500" required placeholder="请填写演示内容"></textarea>
              <button class="primary" type="submit" :disabled="saving || !note.trim()">
                {{ saving ? '正在保存…' : noteAction.label }}
              </button>
            </form>

            <section class="timeline" aria-labelledby="timeline-title">
              <h3 id="timeline-title">操作时间线</h3>
              <ol v-if="detail.events?.length">
                <li v-for="event in detail.events" :key="event.id">
                  <span class="event-name">{{ eventLabels[event.action] || event.action }}</span>
                  <span class="event-meta">{{ event.actorName }} <span aria-hidden="true">/</span> <time :datetime="event.createdAt">{{ eventTime(event.createdAt) }}</time></span>
                </li>
              </ol>
              <p v-else class="muted">暂无操作记录。</p>
            </section>
          </div>
          <p v-else-if="!selectedTask && !detailLoading" class="muted">从随访队列选择一条记录。</p>
        </div>
      </section>
    </div>
  </main>

  <dialog ref="planDialog" aria-labelledby="plan-title" @cancel="saving && $event.preventDefault()">
    <form class="plan-form" @submit.prevent="createPlan">
      <div class="dialog-heading">
        <h2 id="plan-title">安排随访</h2>
        <button class="secondary icon-button" aria-label="关闭" type="button" :disabled="saving" @click="planDialog.close()">×</button>
      </div>
      <label for="plan-patient">患者</label>
      <select id="plan-patient" v-model="plan.patientId" required autofocus>
        <option v-for="patient in patients" :key="patient.id" :value="patient.id">{{ patient.name }}</option>
      </select>
      <label for="plan-date">随访日期</label>
      <input id="plan-date" v-model="plan.dueDate" type="date" required>
      <label for="plan-topic">主题</label>
      <input id="plan-topic" v-model="plan.topic" type="text" maxlength="120" required placeholder="例如：月度随访">
      <p v-if="planError" class="inline-error" role="alert">{{ planError }}</p>
      <div class="dialog-actions">
        <button class="secondary" :disabled="saving" type="button" @click="planDialog.close()">取消</button>
        <button class="primary" :disabled="saving || !plan.topic.trim()" type="submit">{{ saving ? '正在安排…' : '安排随访' }}</button>
      </div>
    </form>
  </dialog>
</template>
