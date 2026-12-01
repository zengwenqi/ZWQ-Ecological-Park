import type { App } from 'vue'
import { ElAlert } from 'element-plus/es/components/alert/index'
import { ElButton } from 'element-plus/es/components/button/index'
import { ElCheckbox } from 'element-plus/es/components/checkbox/index'
import { ElDatePicker } from 'element-plus/es/components/date-picker/index'
import { ElDialog } from 'element-plus/es/components/dialog/index'
import { ElDropdown } from 'element-plus/es/components/dropdown/index'
import { ElDropdownItem } from 'element-plus/es/components/dropdown/index'
import { ElDropdownMenu } from 'element-plus/es/components/dropdown/index'
import { ElForm } from 'element-plus/es/components/form/index'
import { ElFormItem } from 'element-plus/es/components/form/index'
import { ElIcon } from 'element-plus/es/components/icon/index'
import { ElInput } from 'element-plus/es/components/input/index'
import { ElInputNumber } from 'element-plus/es/components/input-number/index'
import { ElLoading } from 'element-plus/es/components/loading/index'
import { ElMenu } from 'element-plus/es/components/menu/index'
import { ElMenuItem } from 'element-plus/es/components/menu/index'
import { ElOption } from 'element-plus/es/components/select/index'
import { ElOptionGroup } from 'element-plus/es/components/select/index'
import { ElPagination } from 'element-plus/es/components/pagination/index'
import { ElPopover } from 'element-plus/es/components/popover/index'
import { ElProgress } from 'element-plus/es/components/progress/index'
import { ElRadio } from 'element-plus/es/components/radio/index'
import { ElRadioButton } from 'element-plus/es/components/radio/index'
import { ElRadioGroup } from 'element-plus/es/components/radio/index'
import { ElSelect } from 'element-plus/es/components/select/index'
import { ElSwitch } from 'element-plus/es/components/switch/index'
import { ElTable } from 'element-plus/es/components/table/index'
import { ElTableColumn } from 'element-plus/es/components/table/index'
import { ElTag } from 'element-plus/es/components/tag/index'
import { ElTimePicker } from 'element-plus/es/components/time-picker/index'
import { ElTooltip } from 'element-plus/es/components/tooltip/index'
import { ElTreeSelect } from 'element-plus/es/components/tree-select/index'
import { ElUpload } from 'element-plus/es/components/upload/index'

import 'element-plus/es/components/alert/style/css'
import 'element-plus/es/components/button/style/css'
import 'element-plus/es/components/checkbox/style/css'
import 'element-plus/es/components/date-picker/style/css'
import 'element-plus/es/components/dialog/style/css'
import 'element-plus/es/components/dropdown/style/css'
import 'element-plus/es/components/form/style/css'
import 'element-plus/es/components/icon/style/css'
import 'element-plus/es/components/input/style/css'
import 'element-plus/es/components/input-number/style/css'
import 'element-plus/es/components/loading/style/css'
import 'element-plus/es/components/menu/style/css'
import 'element-plus/es/components/message/style/css'
import 'element-plus/es/components/message-box/style/css'
import 'element-plus/es/components/pagination/style/css'
import 'element-plus/es/components/popover/style/css'
import 'element-plus/es/components/progress/style/css'
import 'element-plus/es/components/radio/style/css'
import 'element-plus/es/components/select/style/css'
import 'element-plus/es/components/switch/style/css'
import 'element-plus/es/components/table/style/css'
import 'element-plus/es/components/tag/style/css'
import 'element-plus/es/components/time-picker/style/css'
import 'element-plus/es/components/tooltip/style/css'
import 'element-plus/es/components/tree-select/style/css'
import 'element-plus/es/components/upload/style/css'

const components = [
  ElAlert,
  ElButton,
  ElCheckbox,
  ElDatePicker,
  ElDialog,
  ElDropdown,
  ElDropdownItem,
  ElDropdownMenu,
  ElForm,
  ElFormItem,
  ElIcon,
  ElInput,
  ElInputNumber,
  ElMenu,
  ElMenuItem,
  ElOption,
  ElOptionGroup,
  ElPagination,
  ElPopover,
  ElProgress,
  ElRadio,
  ElRadioButton,
  ElRadioGroup,
  ElSelect,
  ElSwitch,
  ElTable,
  ElTableColumn,
  ElTag,
  ElTimePicker,
  ElTooltip,
  ElTreeSelect,
  ElUpload,
]

/** 只注册当前用到的组件，保持按需引入与体积可控 */
export function setupElementPlus(app: App): void {
  for (const component of components) {
    app.component(component.name!, component)
  }
  app.use(ElLoading)
}
