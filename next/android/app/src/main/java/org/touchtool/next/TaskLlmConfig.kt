package org.touchtool.next

import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.*
import android.widget.*
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** 仅由设置中的「云端 LLM」入口调用。 */
internal object TaskLlmConfig{
    private val worker=Executors.newSingleThreadExecutor()
    fun summary(context:Context):String{
        val active=TaskLlm.load(context).selected?:return context.getString(R.string.llm_config_unconfigured)
        val state=if(active.encrypted.isBlank())R.string.llm_config_key_unconfigured else R.string.llm_config_key_configured
        return context.getString(R.string.llm_config_summary,active.item.title,active.model,context.getString(state))
    }
    fun show(context:Context){Editor(ContextThemeWrapper(context,R.style.TaskLlmTheme)).show()}

    private class Editor(val c:Context){
        val root=LayoutInflater.from(c).inflate(R.layout.dialog_llm_config,null,false)
        val profiles=TaskLlm.load(c)
        val rows=profiles.profiles.toMutableList().apply{if(isEmpty())add(TaskLlm.Profile())}
        var current=profiles.selected?:rows.first()
        val profile=root.findViewById<AutoCompleteTextView>(R.id.profileEdit)
        val model=root.findViewById<AutoCompleteTextView>(R.id.modelEdit)
        val name=root.findViewById<EditText>(R.id.nameEdit)
        val url=root.findViewById<EditText>(R.id.baseUrlEdit)
        val key=root.findViewById<EditText>(R.id.apiKeyEdit)
        val group=root.findViewById<ChipGroup>(R.id.providerGroup)
        val hint=root.findViewById<TextView>(R.id.formHint)
        val status=root.findViewById<TextView>(R.id.testResult)
        val button=root.findViewById<Button>(R.id.testButton)
        val chips=TaskLlm.providers.associateWith{provider->
            (LayoutInflater.from(c).inflate(R.layout.llm_filter_chip,group,false) as Chip).apply{
                id=View.generateViewId()
                isCheckable=true
                text=provider.title
                group.addView(this)
            }
        }
        var dirty=false
        var loading=false
        var next=1
        val epoch=AtomicInteger()
        val dialog=MaterialAlertDialogBuilder(c).setTitle(R.string.llm_config_title)
            .setView(root).setNegativeButton(R.string.llm_config_close,null).create()

        fun show(){
            key.isSaveEnabled=false
            if(Build.VERSION.SDK_INT>=26)key.importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            profile.threshold=0
            profile.setOnClickListener{profile.showDropDown()}
            profile.setOnItemClickListener{_,_,i,_->
                val item=rows[i]
                profile.setText(current.title,false)
                if(item!==current)discard(true){load(item)}
            }
            model.setOnClickListener{model.showDropDown()}
            group.setOnCheckedStateChangeListener{_,ids->
                val provider=chips.entries.find{it.value.id in ids}?.key
                if(!loading&&provider!=null){
                    url.setText(provider.base)
                    if(provider.id!="ollama")model.setText(provider.models.firstOrNull().orEmpty(),false)
                    suggestions(provider)
                    val tips=mutableListOf(c.getString(R.string.llm_config_provider_switch,provider.title))
                    if(provider.id=="ollama")tips.add(c.getString(R.string.llm_config_ollama_hint))
                    if(!key.text.isNullOrBlank())tips.add(c.getString(R.string.llm_config_provider_key_warn))
                    info(tips.joinToString("；"))
                    dirty=true
                }
            }
            for((field,layout) in listOf(name to R.id.nameLayout,url to R.id.baseUrlLayout,
                model to R.id.modelLayout,key to R.id.apiKeyLayout)){
                field.doAfterTextChanged{
                    if(!loading){
                        dirty=true
                        epoch.incrementAndGet()
                        root.findViewById<TextInputLayout>(layout).error=null
                        status.visibility=View.GONE
                        button.isEnabled=true
                    }
                }
            }
            root.findViewById<View>(R.id.newProfileButton).setOnClickListener{discard(false){
                val item=TaskLlm.Profile(name=c.getString(R.string.llm_config_new_name,next++))
                rows.add(item);load(item);info(c.getString(R.string.llm_config_unconfigured))
            }}
            root.findViewById<View>(R.id.duplicateProfileButton).setOnClickListener{discard(false){
                val copy=current.copy(id=UUID.randomUUID().toString(),name=c.getString(R.string.llm_config_copy_name,current.title))
                rows.add(copy);load(copy)
            }}
            root.findViewById<View>(R.id.deleteProfileButton).setOnClickListener{
                MaterialAlertDialogBuilder(c).setTitle(R.string.llm_config_delete_title)
                    .setMessage(c.getString(R.string.llm_config_delete_message,current.title))
                    .setNegativeButton(android.R.string.cancel,null).setPositiveButton(R.string.llm_config_delete){_,_->
                        if(runCatching{TaskLlm.persist(c,current,true)}.isSuccess){
                            rows.remove(current)
                            if(rows.isEmpty())rows.add(TaskLlm.Profile())
                            load(rows.first())
                            refresh()
                        }else info(c.getString(R.string.llm_config_key_encrypt_failed))
                    }.show()
            }
            root.findViewById<View>(R.id.pasteKeyButton).setOnClickListener{
                val clip=c.getSystemService(ClipboardManager::class.java)?.primaryClip
                if(clip!=null&&clip.itemCount>0)clip.getItemAt(0).text?.let{key.setText(it);key.setSelection(key.length())}
            }
            button.setOnClickListener{submit(false)}
            root.findViewById<View>(R.id.saveButton).setOnClickListener{submit(true)}
            load(current)
            dialog.setOnDismissListener{epoch.incrementAndGet();key.text?.clear()}
            dialog.show()
            dialog.getButton(-2).setOnClickListener{discard(false){dialog.dismiss()}}
            val screen=c.resources.displayMetrics
            val wide=c.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE
            dialog.window?.apply{
                addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                setLayout(minOf(screen.widthPixels-(32*screen.density).toInt(),
                    ((if(wide)760 else 420)*screen.density).toInt()),(screen.heightPixels*.94f).toInt())
            }
        }
        fun refresh(){
            Bridge.task(22,summary(c))
            RustView.refreshAll()
        }
        fun suggestions(provider:TaskLlm.Provider){
            val options=(provider.models+model.text.toString()).filter{it.isNotBlank()}.distinct()
            model.setAdapter(ArrayAdapter(c,android.R.layout.simple_dropdown_item_1line,options))
        }
        fun load(item:TaskLlm.Profile){
            epoch.incrementAndGet()
            loading=true
            current=item
            profile.setAdapter(ArrayAdapter(c,android.R.layout.simple_dropdown_item_1line,rows.map{it.title}))
            profile.setText(item.title,false)
            group.check(chips.getValue(item.item).id)
            name.setText(item.name)
            url.setText(item.base)
            model.setText(item.model,false)
            suggestions(item.item)
            key.setText(TaskLlm.reveal(item))
            for(field in listOf(R.id.nameLayout,R.id.baseUrlLayout,R.id.modelLayout,R.id.apiKeyLayout))
                root.findViewById<TextInputLayout>(field).error=null
            info(if(key.text.isNullOrEmpty())c.getString(R.string.llm_config_key_missing)else "")
            status.visibility=View.GONE
            dirty=false;loading=false;button.isEnabled=true
        }
        fun info(text:String){
            hint.text=text
            hint.visibility=if(text.isEmpty())View.GONE else View.VISIBLE
            hint.setTextColor(MaterialColors.getColor(hint,androidx.appcompat.R.attr.colorPrimary))
        }
        fun discard(switch:Boolean,go:()->Unit){
            if(!dirty){go();return}
            MaterialAlertDialogBuilder(c)
                .setTitle(if(switch)R.string.llm_config_switch_title else R.string.llm_config_discard_title)
                .setMessage(if(switch)R.string.llm_config_switch_message else R.string.llm_config_discard_message)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(R.string.llm_config_discard){_,_->go()}.show()
        }

        /** 只在点击测试和保存时读取密钥；关闭后丢弃异步结果。 */
        fun submit(save:Boolean){
            val provider=chips.entries.first{it.value.isChecked}.key
            val base=TaskLlm.normalize(url.text.toString())
            val modelName=model.text.toString().trim()
            val secret=TaskLlm.apiKey(key.text.toString())
            val errors=mapOf(
                R.id.baseUrlLayout to when{base.isEmpty()->R.string.llm_config_error_base_empty
                    !TaskLlm.validBase(base)->R.string.llm_config_error_base_invalid;else->0},
                R.id.modelLayout to when{modelName.isEmpty()->R.string.llm_config_error_model_empty
                    '\n' in modelName||'\r' in modelName->R.string.llm_config_error_model_invalid;else->0},
                R.id.apiKeyLayout to when{secret.isEmpty()->R.string.llm_config_error_key_empty
                    secret.any{it.isWhitespace()}->R.string.llm_config_error_key_space;else->0}
            )
            for((layout,error) in errors)root.findViewById<TextInputLayout>(layout).error=if(error!=0)c.getString(error)else null
            if(errors.values.any{it!=0})return
            val tips=mutableListOf<String>()
            val raw=url.text.toString()
            if(!raw.contains("://"))tips.add(c.getString(R.string.llm_config_hint_scheme_added))
            if(raw.contains("/chat/completions",true))tips.add(c.getString(R.string.llm_config_hint_chat_suffix_removed))
            if(raw.endsWith("/"))tips.add(c.getString(R.string.llm_config_hint_slash_removed))
            if(' ' in modelName)tips.add(c.getString(R.string.llm_config_hint_model_space))
            if(secret!=key.text.toString().trim())tips.add(c.getString(R.string.llm_config_hint_bearer))
            if(secret.length<8)tips.add(c.getString(R.string.llm_config_hint_key_short))
            info(tips.joinToString("；"))
            url.setText(base)
            model.setText(modelName,false)
            key.setText(secret)
            val item=current.copy(provider=provider.id,name=name.text.toString().trim(),base=base,model=modelName)
            if(save){
                if(runCatching{TaskLlm.persist(c,TaskLlm.seal(item,secret))}.isFailure){
                    root.findViewById<TextInputLayout>(R.id.apiKeyLayout).error=c.getString(R.string.llm_config_key_encrypt_failed)
                    return
                }
                refresh()
                Toast.makeText(c,c.getString(R.string.llm_config_saved,provider.title,modelName),Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }else{
                val token=epoch.incrementAndGet()
                button.isEnabled=false
                status.visibility=View.VISIBLE
                status.setText(R.string.llm_config_testing)
                status.setTextColor(MaterialColors.getColor(status,androidx.appcompat.R.attr.colorPrimary))
                worker.execute{
                    val (ok,message)=runCatching{TaskLlm.test(c,item,secret){epoch.get()==token}}
                        .getOrElse{false to c.getString(R.string.llm_config_test_network)}
                    root.post{
                        if(epoch.get()==token){
                            button.isEnabled=true
                            status.text=message
                            status.setTextColor(MaterialColors.getColor(status,if(ok)androidx.appcompat.R.attr.colorPrimary else androidx.appcompat.R.attr.colorError))
                        }
                    }
                }
            }
        }
    }
}
