<script setup lang="ts">
import { computed, h, onMounted, reactive, ref } from 'vue';
import type { DataTableColumns } from 'naive-ui';
import { useMessage } from 'naive-ui';
import { RefreshCw, RotateCcw, Search } from 'lucide-vue-next';
import { getLoginLogs, getOperationLogs } from '@/api/logs';
import { getUsers } from '@/api/users';
import ErrorBanner from '@/components/common/ErrorBanner.vue';
import PageHeader from '@/components/common/PageHeader.vue';
import StatusPill from '@/components/common/StatusPill.vue';
import type { LoginLog, ManagedUser, OperationLog, PageResult } from '@/types';
import { getErrorMessage } from '@/utils/errors';

const message = useMessage();
const activeTab = ref('login');
const loading = ref(false);
const errorMessage = ref('');
const loginResult = ref<PageResult<LoginLog>>({ records: [], page: 1, pageSize: 10, total: 0 });
const operationResult = ref<PageResult<OperationLog>>({ records: [], page: 1, pageSize: 10, total: 0 });
const userDirectory = ref<Record<string, ManagedUser>>({});
type TimeRange = [number, number] | null;

const loginQuery = reactive({ username: '', success: null as boolean | null, timeRange: null as TimeRange, page: 1, pageSize: 10 });
const operationQuery = reactive({
  username: '',
  moduleName: null as string | null,
  responseStatusClass: null as number | null,
  requestPath: '',
  timeRange: null as TimeRange,
  page: 1,
  pageSize: 10,
});

const activeResult = computed(() => (activeTab.value === 'login' ? loginResult.value : operationResult.value));
const activeUsername = computed({
  get: () => (activeTab.value === 'login' ? loginQuery.username : operationQuery.username),
  set: (value: string) => {
    if (activeTab.value === 'login') loginQuery.username = value;
    else operationQuery.username = value;
  },
});
const activeTimeRange = computed({
  get: () => (activeTab.value === 'login' ? loginQuery.timeRange : operationQuery.timeRange),
  set: (value: TimeRange) => {
    if (activeTab.value === 'login') loginQuery.timeRange = value;
    else operationQuery.timeRange = value;
  },
});
const loginStatusOptions = [
  { label: '成功', value: true },
  { label: '失败', value: false },
];
const operationStatusOptions = [
  { label: '2xx 成功', value: 2 },
  { label: '3xx 重定向', value: 3 },
  { label: '4xx 客户端错误', value: 4 },
  { label: '5xx 服务端错误', value: 5 },
];
const moduleOptions = [
  'auth',
  'dashboard',
  'admin',
  'logs',
  'pipeline',
  'system',
  'agent',
  'saved-view',
  'api',
].map((value) => ({ label: value, value }));

type LogUserRow = {
  username: string;
  displayName?: string | null;
  userDisplayName?: string | null;
  roles?: string[] | null;
  roleLabels?: string[] | null;
};

const builtInUserNames: Record<string, string> = {
  admin: '系统管理员',
  analyst: '数据分析师',
  viewer: '演示用户',
  teacher: '教师用户',
};

const builtInUserRoles: Record<string, string> = {
  admin: '管理员',
  analyst: '分析师',
  viewer: '查看者',
  teacher: '教师',
};

const roleLabels: Record<string, string> = {
  admin: '管理员',
  analyst: '分析师',
  viewer: '查看者',
};

function resolveLogUserName(row: LogUserRow) {
  const user = userDirectory.value[row.username];
  return user?.displayName || row.displayName || row.userDisplayName || builtInUserNames[row.username] || row.username || '-';
}

function resolveLogUserRole(row: LogUserRow) {
  const user = userDirectory.value[row.username];
  const labels = (user?.roleLabels || row.roleLabels)?.filter(Boolean);
  if (labels?.length) return labels.join('、');
  const roles = (user?.roles || row.roles)?.map((role) => roleLabels[role] || role).filter(Boolean);
  if (roles?.length) return roles.join('、');
  return builtInUserRoles[row.username] || '';
}

function renderLogUser(row: LogUserRow) {
  const username = row.username || '-';
  const role = resolveLogUserRole(row);
  const meta = role ? `账号：${username} · 身份：${role}` : `账号：${username}`;
  return h('div', { class: 'min-w-[140px] leading-snug' }, [
    h('p', { class: 'truncate font-medium text-primary' }, resolveLogUserName(row)),
    h('p', { class: 'mt-1 truncate text-xs text-muted' }, meta),
  ]);
}

const loginColumns: DataTableColumns<LoginLog> = [
  { title: '用户', key: 'username', minWidth: 170, render: (row) => renderLogUser(row) },
  {
    title: '结果',
    key: 'success',
    render(row) {
      return h(StatusPill, { status: row.success ? 'success' : 'failed', label: row.success ? '成功' : '失败' });
    },
  },
  { title: 'IP 地址', key: 'ipAddress', ellipsis: { tooltip: true } },
  { title: '失败原因', key: 'failureReason', render: (row) => row.failureReason || '-' },
  { title: '时间', key: 'createdAt', ellipsis: { tooltip: true } },
];

const operationColumns: DataTableColumns<OperationLog> = [
  { title: '用户', key: 'username', minWidth: 170, render: (row) => renderLogUser(row) },
  { title: '模块', key: 'moduleName' },
  { title: '动作', key: 'actionName', ellipsis: { tooltip: true } },
  { title: '路径', key: 'requestPath', ellipsis: { tooltip: true } },
  {
    title: '状态码',
    key: 'responseStatus',
    render(row) {
      return h(StatusPill, { status: row.responseStatus < 400 ? 'success' : 'failed', label: String(row.responseStatus) });
    },
  },
  { title: '耗时', key: 'latencyMs', render: (row) => `${row.latencyMs} ms` },
  { title: '时间', key: 'createdAt', ellipsis: { tooltip: true } },
];

async function loadUserDirectory() {
  try {
    const users = await getUsers();
    userDirectory.value = Object.fromEntries(users.map((user) => [user.username, user]));
  } catch {
    userDirectory.value = {};
  }
}

async function loadData() {
  loading.value = true;
  try {
    if (activeTab.value === 'login') {
      const params = {
        username: loginQuery.username || undefined,
        success: loginQuery.success ?? undefined,
        ...timeParams(loginQuery.timeRange),
        page: loginQuery.page,
        pageSize: loginQuery.pageSize,
      };
      loginResult.value = await getLoginLogs(params);
    } else {
      const params = {
        username: operationQuery.username || undefined,
        moduleName: operationQuery.moduleName || undefined,
        responseStatusClass: operationQuery.responseStatusClass ?? undefined,
        requestPath: operationQuery.requestPath || undefined,
        ...timeParams(operationQuery.timeRange),
        page: operationQuery.page,
        pageSize: operationQuery.pageSize,
      };
      operationResult.value = await getOperationLogs(params);
    }
    errorMessage.value = '';
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '日志数据加载失败');
    message.error(errorMessage.value);
  } finally {
    loading.value = false;
  }
}

function resetQuery() {
  if (activeTab.value === 'login') {
    loginQuery.username = '';
    loginQuery.success = null;
    loginQuery.timeRange = null;
    loginQuery.page = 1;
  } else {
    operationQuery.username = '';
    operationQuery.moduleName = null;
    operationQuery.responseStatusClass = null;
    operationQuery.requestPath = '';
    operationQuery.timeRange = null;
    operationQuery.page = 1;
  }
  loadData();
}

function handlePageChange(page: number) {
  if (activeTab.value === 'login') loginQuery.page = page;
  else operationQuery.page = page;
  loadData();
}

function handlePageSizeChange(pageSize: number) {
  if (activeTab.value === 'login') {
    loginQuery.pageSize = pageSize;
    loginQuery.page = 1;
  } else {
    operationQuery.pageSize = pageSize;
    operationQuery.page = 1;
  }
  loadData();
}

function timeParams(range: TimeRange) {
  if (!range) return {};
  return {
    startTime: formatLocalDateTime(range[0]),
    endTime: formatLocalDateTime(range[1]),
  };
}

function formatLocalDateTime(value: number) {
  const date = new Date(value);
  const pad = (part: number) => String(part).padStart(2, '0');
  return [
    date.getFullYear(),
    pad(date.getMonth() + 1),
    pad(date.getDate()),
  ].join('-') + `T${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

onMounted(() => {
  void loadUserDirectory();
  void loadData();
});
</script>

<template>
  <div>
    <PageHeader title="日志中心" subtitle="集中查看登录日志与操作日志，支持按用户、状态和分页筛选，体现系统审计能力。" />

    <ErrorBanner :message="errorMessage" @retry="loadData" />

    <section class="glass-panel rounded-lg p-5">
      <div class="mb-5 space-y-3">
        <div class="grid grid-cols-1 items-end gap-3 md:grid-cols-2 xl:grid-cols-3 2xl:grid-cols-[180px_170px_170px_minmax(220px,1fr)_minmax(260px,320px)]">
          <n-form-item label="用户" :show-feedback="false">
            <n-input v-model:value="activeUsername" placeholder="输入账号" clearable @keyup.enter="loadData" />
          </n-form-item>
          <n-form-item v-if="activeTab === 'login'" label="登录结果" :show-feedback="false">
            <n-select
              v-model:value="loginQuery.success"
              clearable
              placeholder="全部"
              :options="loginStatusOptions"
            />
          </n-form-item>
          <n-form-item v-else label="HTTP 状态" :show-feedback="false">
            <n-select
              v-model:value="operationQuery.responseStatusClass"
              clearable
              placeholder="全部"
              :options="operationStatusOptions"
            />
          </n-form-item>
          <n-form-item v-if="activeTab === 'operation'" label="模块" :show-feedback="false">
            <n-select
              v-model:value="operationQuery.moduleName"
              clearable
              filterable
              placeholder="全部模块"
              :options="moduleOptions"
            />
          </n-form-item>
          <n-form-item v-if="activeTab === 'operation'" label="路径" :show-feedback="false">
            <n-input v-model:value="operationQuery.requestPath" placeholder="/api/..." clearable @keyup.enter="loadData" />
          </n-form-item>
          <n-form-item label="时间范围" :show-feedback="false">
            <n-date-picker
              v-model:value="activeTimeRange"
              type="datetimerange"
              clearable
              class="w-full"
            />
          </n-form-item>
        </div>
        <div class="flex flex-wrap items-center justify-end gap-3">
          <div class="whitespace-nowrap text-sm text-muted">当前共 {{ activeResult.total }} 条</div>
          <n-button secondary class="shrink-0" @click="resetQuery">
            <template #icon>
              <RotateCcw :size="16" />
            </template>
            重置
          </n-button>
          <n-button type="primary" class="shrink-0" :loading="loading" @click="loadData">
            <template #icon>
              <Search :size="16" />
            </template>
            查询
          </n-button>
        </div>
      </div>

      <n-tabs v-model:value="activeTab" type="segment" animated @update:value="loadData">
        <n-tab-pane name="login" tab="登录日志">
          <n-data-table
            :columns="loginColumns"
            :data="loginResult.records"
            :loading="loading"
            :bordered="false"
            remote
            :pagination="{
              page: loginQuery.page,
              pageSize: loginQuery.pageSize,
              itemCount: loginResult.total,
              pageSizes: [10, 20, 50],
              showSizePicker: true,
              prefix: () => `共 ${loginResult.total} 条`,
              onChange: handlePageChange,
              onUpdatePageSize: handlePageSizeChange,
            }"
          />
        </n-tab-pane>
        <n-tab-pane name="operation" tab="操作日志">
          <n-data-table
            :columns="operationColumns"
            :data="operationResult.records"
            :loading="loading"
            :bordered="false"
            remote
            :pagination="{
              page: operationQuery.page,
              pageSize: operationQuery.pageSize,
              itemCount: operationResult.total,
              pageSizes: [10, 20, 50],
              showSizePicker: true,
              prefix: () => `共 ${operationResult.total} 条`,
              onChange: handlePageChange,
              onUpdatePageSize: handlePageSizeChange,
            }"
          />
        </n-tab-pane>
      </n-tabs>

      <div class="mt-4 flex justify-end">
        <n-button quaternary :loading="loading" @click="loadData">
          <template #icon>
            <RefreshCw :size="16" />
          </template>
          刷新日志
        </n-button>
      </div>
    </section>
  </div>
</template>
