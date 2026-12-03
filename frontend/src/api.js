const readableErrors = {
  400: '请检查填写的信息后重试。',
  401: '演示账号无法登录，请检查服务配置。',
  403: '当前身份没有执行这项操作的权限。',
  404: '这条随访记录已不可用。',
  409: '随访记录刚刚有更新，请查看最新状态。',
  500: '服务暂时无法处理这项请求，请稍后重试。',
}

// Public demo credentials are held in memory. No browser storage is used.
export async function request(account, path, { payload } = {}) {
  let response
  try {
    response = await fetch(`/api${path}`, {
      method: payload === undefined ? 'GET' : 'POST',
      headers: {
        Accept: 'application/json',
        Authorization: `Basic ${btoa(`${account}:demo-local`)}`,
        ...(payload === undefined ? {} : { 'Content-Type': 'application/json' }),
      },
      ...(payload === undefined ? {} : { body: JSON.stringify(payload) }),
    })
  } catch {
    throw new Error('无法连接随访服务，请检查本地服务是否已启动。')
  }

  const type = response.headers.get('content-type') || ''
  const data = type.includes('json') ? await response.json().catch(() => null) : null
  if (!response.ok) {
    const message = response.status >= 500
      ? readableErrors[500]
      : data?.message || readableErrors[response.status] || '请求失败，请稍后重试。'
    const error = new Error(message)
    error.status = response.status
    throw error
  }
  if (data === null) {
    throw new Error('随访服务返回了无法读取的数据。')
  }
  return data
}
