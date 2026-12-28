[English](setup.md)

# NextGen NPC 安装与设置

<p>先按第 1 节安装模组，再根据第 2 节选择模型。使用在线模型请参阅<a href="#zh-online">第 3A 节</a>，使用本地模型请参阅<a href="#zh-local">第 3B 节</a>。完成设置后，按第 4 节的步骤与 Amy 对话。</p>
<h2>1. 安装模组</h2>
<ol>
<li>在 Steam 创意工坊订阅以下三个模组：<a href="https://steamcommunity.com/sharedfiles/filedetails/?id=3619862853">ZombieBuddy</a>、<a href="https://steamcommunity.com/sharedfiles/filedetails/?id=3863417760">NextGen NPC Framework</a> 和 <a href="https://steamcommunity.com/sharedfiles/filedetails/?id=3863419240">NextGen NPC - Amy</a>。</li>
<li><b>安装 ZombieBuddy（仅需安装一次）。</b>订阅后，还需配置游戏，使其在启动时加载 ZombieBuddy。<p>Windows 用户可通过 ZombieBuddy 创意工坊页面上的链接下载 <code>ZombieBuddyInstaller.exe</code>。运行安装程序，依次选择 <b>Install or update ZombieBuddy</b> 和 <b>Both (recommended)</b>。如果安装程序提示关闭 Steam，请退出 Steam。</p><p>使用 macOS、Linux 或需要手动安装时，请按 ZombieBuddy 创意工坊页面上的说明操作。</p></li>
<li>启动《僵尸毁灭工程》（Build 42）。在 <b>ZombieBuddy Java Mod Approval</b> 窗口中，勾选 <b>NextGen NPC Framework</b> 所在行的 <b>Allow</b>。如需保存授权设置，同时勾选 <b>Save decisions to disk</b>。点击 <b>OK</b> 确认。
<img src="zombiebuddy-approval.jpg" alt="ZombieBuddy 授权窗口中 NextGen NPC Framework 对应的 Allow 复选框">
<br><i>模组更新后，授权窗口会再次出现。重新勾选 Allow 并点击 OK。</i></li>
<li>在主菜单的「模组」中启用 <b>NextGen NPC Framework</b> 和 <b>NextGen NPC - Amy</b>，并确认目标存档的模组列表中也已启用这两个模组。仅支持单人模式，可用于新存档和已有存档。</li>
</ol>
<blockquote>如果首次启动时未出现授权窗口，且屏幕左上角没有显示「ZombieBuddy loaded」，请检查 ZombieBuddy 是否已安装。Windows 用户可重新运行第 2 步中的安装程序。</blockquote>
<blockquote>在已有存档中启用模组前，建议先备份存档。模组更新后，如果 Steam 未下载新版本，请重启 Steam。</blockquote>
<h2>2. 选择在线模型或本地模型</h2>
<table><tr><th>对比项</th><th>在线模型</th><th>本地模型</th></tr>
<tr><td><b>费用</b></td><td>按用量计费。使用默认模型时，每小时约 0.30 至 0.60 美元，实际费用取决于服务商和用量。</td><td>本地运行，无需支付 API 调用费。</td></tr>
<tr><td><b>响应时间</b></td><td>约 1 秒。</td><td>使用高端显卡时约 5 至 8 秒。</td></tr>
<tr><td><b>测试表现</b></td><td>支持多语言对话、多步骤任务和日程安排。</td><td>可执行简单指令。测试中曾出现未按日程执行任务、用英文回答中文问题的情况。</td></tr>
<tr><td><b>使用条件</b></td><td>模型服务商的账号和 API 密钥。</td><td>除游戏占用的显存外，还需约 8 GB 可用显存。</td></tr></table>
<p>建议首次使用时选择在线模型。本地模型支持仍处于实验阶段。</p>
<h2 id="zh-online">3A. 配置在线模型</h2>
<p>选择以下任一服务，按对应步骤设置。</p><h3>DeepSeek</h3>
<ol>
<li>在 <a href="https://platform.deepseek.com">DeepSeek 开放平台</a>注册账号并充值，然后创建并复制 API 密钥。</li>
<li>在游戏中打开 <b>选项 &gt; 模组 &gt; NextGen NPC</b>，将密钥粘贴到「API 密钥」输入框。</li>
<li>点击「显示高级设置」，按下表填写。
<table><tr><th>设置项</th><th>设置值</th></tr>
<tr><td>接口地址</td><td><code>https://api.deepseek.com/v1</code></td></tr>
<tr><td>模型</td><td><code>deepseek-flash</code></td></tr>
<tr><td>备用模型</td><td>清空此项</td></tr></table></li>
<li>点击「接受」保存设置，然后载入存档。</li>
</ol>
<blockquote>使用 DeepSeek 时可直接输入文字。如需语音输入，请另行配置语音识别服务。</blockquote>
<h3>OpenRouter（默认服务）</h3>
<ol>
<li>在 <a href="https://openrouter.ai">OpenRouter</a> 注册账号并充值。按<a href="https://openrouter.ai/docs/api-reference/authentication">官方说明</a>创建并复制 API 密钥。建议为密钥设置消费上限。</li>
<li>在游戏中打开 <b>选项 &gt; 模组 &gt; NextGen NPC</b>，将密钥粘贴到「API 密钥」输入框。</li>
<li>默认配置已使用 OpenRouter，无需修改接口地址和模型名称。点击「接受」保存设置，然后载入存档。</li>
</ol>
<h3>其他在线服务</h3><p>在 <b>选项 &gt; 模组 &gt; NextGen NPC</b> 中填写所选服务的 API 密钥，点击「显示高级设置」，按下表填写接口地址和模型名称。</p>
<table><tr><th>服务商</th><th>接口地址</th><th>模型</th></tr>
<tr><td>Google Gemini</td><td><code>https://generativelanguage.googleapis.com/v1beta/openai</code></td><td><code>gemini-3-flash-preview</code></td></tr>
<tr><td>OpenAI</td><td><code>https://api.openai.com/v1</code></td><td><code>gpt-6-luna</code></td></tr>
<tr><td>Claude</td><td><code>https://api.anthropic.com/v1</code></td><td><code>claude-haiku-5-5</code></td></tr></table>
<p>默认的备用模型名称仅适用于 OpenRouter。切换服务商时，请清空「备用模型」，或填写新服务商提供的另一个模型名称。点击「接受」保存设置，然后载入存档。</p><p>使用表中的 Gemini 或 OpenAI 模型时，可直接使用语音输入。使用 Claude 时，需另行配置语音识别服务。</p>
<h2 id="zh-local">3B. 配置本地模型（实验性）</h2>
<p>以下测试使用 Ollama，测试设备为配备 RTX 5080（16 GB 显存）的笔记本电脑。测试时间较短，尚未验证长时间运行的稳定性。</p>
<h3>Ollama</h3>
<ol>
<li>安装 <a href="https://ollama.com">Ollama</a>。</li>
<li>在终端中运行 <code>ollama pull qwen3.5:9b</code> 下载模型。该模型在本次测试中表现最好，占用约 6 至 7 GB 显存。也可使用 <code>gemma4:12b-it-qat</code>，显存占用约为 8 GB。</li>
<li><b>将上下文长度设为 32K。</b>模组每次请求会发送约 17,500 个 token。如果上下文长度仅为 4,096 个 token，模型可能无法回复。<p>在 Ollama 设置中将 <b>Context length</b> 调至 32K，或设置环境变量 <code>OLLAMA_CONTEXT_LENGTH=32768</code> 后重启 Ollama。本次测试使用了环境变量。</p></li>
<li>在游戏中打开 <b>选项 &gt; 模组 &gt; NextGen NPC</b>，点击「显示高级设置」，按下表填写。
<table><tr><th>设置项</th><th>设置值</th></tr>
<tr><td>API 密钥</td><td>留空</td></tr>
<tr><td>接口地址</td><td><code>http://localhost:11434/v1</code></td></tr>
<tr><td>模型</td><td><code>qwen3.5:9b</code>（名称须与 <code>ollama list</code> 列出的模型名称完全一致）</td></tr>
<tr><td>备用模型</td><td>留空</td></tr>
<tr><td>思考强度</td><td>无</td></tr>
<tr><td>回应时限（秒）</td><td>60</td></tr></table></li>
<li>点击「接受」保存设置。确认 Ollama 正在运行后，载入存档。首次请求时需要加载模型，响应时间较长。</li>
</ol>
<h3>LM Studio</h3>
<p>在 LM Studio 中加载模型时，将上下文长度设为 32K，然后启动本地服务器。游戏内的设置参照上表，将「接口地址」改为 <code>http://localhost:1234/v1</code>，并在「模型」中填写服务器列出的模型名称。此配置尚未测试。</p>
<h3>llama.cpp</h3>
<p>启动服务器时，将并行槽位设为 1，并保证上下文长度足够，例如 <code>-c 32768 -np 1</code>。每次请求约 18K token，多槽位时缓存会相互挤占。如模型不支持「最少」思考强度，改选「低」或「无」。此配置来自玩家反馈，尚未测试。</p>
<blockquote>本地模型支持文字输入。如需语音输入，请另行配置语音识别服务。</blockquote>
<h2>4. 招募 Amy 并与她对话</h2>
<ol>
<li>载入存档后，玩家会收到 Amy 的求救消息。前往地图上标记的房屋，清除屋外的丧尸。</li>
<li><b>文字输入：</b>按 <b>G</b> 或鼠标侧键 5 打开对话栏，输入问题或指令。支持中文输入。</li>
<li><b>语音输入：</b>按住 <b>Caps Lock</b> 或鼠标侧键 4 说话。松开按键后，系统会将语音转换为文字并发送给 Amy。</li>
<li><b>指定目标：</b>将鼠标移到物品或地点上，按<b>鼠标中键</b>或<b>句号键（.）</b>标记目标。Amy 会根据标记判断下一条消息所指的目标。例如，标记容器后输入“搜一下这个”，或标记地点后输入“在那里等我”。</li>
</ol>
<blockquote>菜单语言跟随游戏的语言设置（英文或简体中文）。Amy 会使用玩家输入的语言回复。</blockquote>
<h2>5. 设置项说明</h2>
<p>设置路径为 <b>选项 &gt; 模组 &gt; NextGen NPC</b>。可在此修改快捷键。</p>
<table><tr><th>设置项</th><th>默认值</th><th>说明</th></tr>
<tr><td><b>API 密钥</b></td><td>空</td><td>填写模型服务商提供的密钥。本地模型可留空。密钥保存在本机的 <code>Zomboid/Lua/ModOptions.ini</code> 文件中，请勿分享该文件。</td></tr>
<tr><td><b>打开对话栏</b></td><td>G</td><td>打开或关闭 Amy 的对话栏。</td></tr>
<tr><td><b>鼠标侧键5也能打开</b></td><td>开</td><td>允许使用鼠标侧键 5 开关对话栏。将该键设为语音键后，此功能不可用。</td></tr>
<tr><td><b>鼠标中键也能指向</b></td><td>开</td><td>按下鼠标滚轮，标记光标所在的物品或地点。</td></tr>
<tr><td><b>指向某物</b></td><td>句号键（.）</td><td>为下一条消息指定目标。对同一目标再次按键可取消标记。</td></tr>
<tr><td><b>你走远时她照常生活（如果严重掉帧请关闭）</b></td><td>开</td><td>玩家离开后，游戏仍会加载 Amy 所在的区域，Amy 可继续执行任务。关闭后，玩家远离时 Amy 会暂停活动，直到玩家返回。</td></tr>
<tr><td><b>关闭时提示新消息</b></td><td>关</td><td>对话栏关闭时显示新消息数量。</td></tr>
<tr><td><b>用语音代替打字</b></td><td>Caps Lock</td><td>按住按键录音，松开后将语音转换为文字并发送。</td></tr>
<tr><td><b>说话用的鼠标键</b></td><td>按住鼠标侧键4</td><td>设置用于语音输入的鼠标按键。</td></tr>
<tr><td><b>她话多不多</b></td><td>正常</td><td>设置 Amy 主动说话的频率，可选「安静」「正常」或「话多」。不影响回复和警告。</td></tr>
<tr><td><b>战斗方式</b></td><td>被动</td><td>「被动」：跟随时只攻击正在袭击玩家或 Amy 的丧尸，驻守时保卫指定区域。<br>「主动」：也会攻击正在接近 Amy 的丧尸和附近倒地的丧尸。<br>「激进」：攻击 15 格内所有可见的丧尸，驻守时在指定区域巡逻。</td></tr>
<tr><td><b>角色卡</b></td><td>空</td><td>留空时使用已启用的角色模组。如需使用自定义角色卡，填写 <code>Zomboid/Lua/llmnpc/cards/</code> 目录下的角色卡文件名。</td></tr></table>
<h3>高级设置</h3>
<table><tr><th>设置项</th><th>默认值</th><th>说明</th></tr>
<tr><td><b>接口地址</b></td><td>OpenRouter</td><td>在线模型服务或本地服务器的 API 地址。</td></tr>
<tr><td><b>模型</b></td><td>google/gemini-3-flash-preview</td><td>填写当前接口支持的模型名称。</td></tr>
<tr><td><b>备用模型</b></td><td>deepseek/deepseek-v4.1-flash</td><td>主模型请求失败或超时时，改用备用模型。备用模型与主模型使用相同的接口地址和 API 密钥。留空可禁用此功能。</td></tr>
<tr><td><b>思考强度</b></td><td>最少</td><td>设置模型生成回复前的推理强度。使用本地模型时建议选择「无」。</td></tr>
<tr><td><b>优先最快的服务商</b></td><td>开</td><td>优先选择响应速度最快的服务商。仅适用于 OpenRouter。</td></tr>
<tr><td><b>自主观察间隔（秒）</b></td><td>25</td><td>设置无对话时 Amy 观察周围环境的时间间隔。每次观察后，Amy 可能主动说话。延长间隔可减少 token 用量。设为 0 时，仅在发生相关事件时触发观察。</td></tr>
<tr><td><b>温度</b></td><td>0.7</td><td>数值越高，回复的措辞变化越多。</td></tr>
<tr><td><b>回应时限（秒）</b></td><td>15</td><td>等待模型回复的最长时间。使用本地模型时建议设为 60 秒。</td></tr>
<tr><td><b>语音接口地址、语音模型、语音 API 密钥</b></td><td>空</td><td>使用独立的语音识别服务时，按服务商要求填写。如需在 DeepSeek、Claude 或本地模型中使用语音输入，请配置这些选项。</td></tr></table>
<blockquote>标有「开发者」的三个选项仅用于测试，建议保持关闭。</blockquote>
<h2>6. 常见问题</h2>
<table><tr><th>问题</th><th>处理方法</th></tr>
<tr><td>未出现授权窗口，也未收到求救消息</td><td>检查游戏启动时是否加载了 ZombieBuddy。按第 1 节第 2 步重新安装。</td></tr>
<tr><td>未勾选 Allow</td><td>在游戏启动过程中按住 Shift，重新打开授权窗口。勾选 NextGen NPC Framework 所在行的 Allow，点击 OK。</td></tr>
<tr><td>ZombieBuddy 显示模组「未签名」</td><td>属正常情况，本模组未附带签名。按第 1 节的步骤勾选 Allow 即可。</td></tr>
<tr><td>提示需要 API 密钥，模组无法启动</td><td>使用在线模型时，在「选项 &gt; 模组 &gt; NextGen NPC」中填写 API 密钥，点击「接受」并重新载入存档。使用本地模型时，检查接口地址是否正确。</td></tr>
<tr><td>在线模型无回复</td><td>检查 API 密钥是否有效、账户余额是否充足，并确认所填接口支持指定的模型。</td></tr>
<tr><td>本地模型无回复</td><td>确认本地服务器已启动，检查上下文长度是否设为 32K。修改后重启模型服务。</td></tr>
<tr><td>本地模型响应缓慢</td><td>将「思考强度」设为「无」。如请求超时，将「回应时限（秒）」设为 60。</td></tr>
<tr><td>其他模组的设置被取消勾选</td><td>此问题已于 12 月 27 日修复。更新 NextGen NPC Framework 后，重新勾选受影响的选项并保存设置。</td></tr>
<tr><td>远离 Amy 后帧率明显下降</td><td>关闭「你走远时她照常生活（如果严重掉帧请关闭）」。关闭后，Amy 在玩家离开期间会暂停活动。</td></tr></table>
<p>如果问题仍未解决，请在创意工坊页面留言，说明操作步骤和具体问题。<b>请勿在留言或截图中公开 API 密钥。</b></p>
