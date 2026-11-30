---
name: zhipin.com
display: Direct hire from BOSS
domains: ["zhipin.com"]
aliases: ["BOSS direct employment", "Boss direct employment", "boss direct employment", "BOSS direct employment web version", "direct employment", "zhipin"]
apps: ["boss-zhipin"]
open: www.zhipin.com
mode: desktop
pace: careful
description: Recruitment website, search for jobs by city, keywords and filter conditions, see job details and salary
---
## what is
The web version of BOSS Direct Recruitment, where job seekers can search for jobs and view job details. There is also a mobile phone with the same name App (see `boss-zhipin`).

## Pages and URLs
- Home page: Opening `https://www.zhipin.com/` will jump to the home page of a certain city, such as `/shenzhen/?seoRefer=index`; "<city>[switch]" at the top can change the city.
- 搜索:`https://www.zhipin.com/web/geek/jobs?query=<编码关键词>&city=<城市代码>`,直接打开即可(写成 `/web/geek/job?…` 会跳到 `/web/geek/jobs`)。页面标题是「「上海招聘」-…」这样,可据此核对城市。
- The city code is a 9-digit number, such as 100010000 for the whole country, 101010100 for Beijing, and 101020100 for Shanghai; see `references/cities.md` for all cities.
- Filter: After selecting the filter item on the page, parameters will be added to the URL, such as work experience 3-5 years `experience=105`, bachelor degree `degree=203`, salary 20-50K `salary=406`, company size 100-499 people `scale=303`; see `references/filters.md` for the codes of each item.
- Recommended positions: After logging in, `/web/geek/jobs` opens without search terms a list of recommendations based on job search expectations; `/web/geek/job-recommend` and "View More" of "Selected Jobs" on the homepage will also jump here. A row of labels at the top of the list: "Recommended", one for each job search expectation (position name plus city), and a "+" at the end to add a new job search expectation; below the labels are filter rows (city, job search type, salary, work experience, academic requirements, company industry, company size, "clear").
- 职位详情:`/job_detail/<职位编号>.html`,编号是一串二十多位的字母数字。列表里每个职位的链接就是这个地址。

## Function
- **Job List**: You must log in to see the full list. Each position has a name, salary, location, experience, education, company name and company financing stage, size, industry, as well as tags, benefits and recruiter.
- **List data**: The list comes from `POST /wapi/zpgeek/search/joblist.json` sent by the page itself, 15 items at a time, and sent twice in a row when it was first opened (items 1–15, 16–30). The returned `zpData` includes `resCount` (total number of results), `hasMore`, `lid` and `jobList`; the fields for each position are in `references/joblist-fields.md`, and the clear text of salary is in `salaryDesc` (such as "40-70K·15 salary"). These responses can be read using web_capture.
- **Position details**: Click on the job card in the list, the details will be displayed on the right side of the same page, and the URL remains unchanged; when you open the details page address, you will see the entire page. The details page contains the job title, recruitment status, salary, location, experience, education, company (financing stage, scale, industry), recruiter (name, position, online or not), benefits, job tag, job description, company introduction, business information, work address and update time; the salary in the body of the details page is normal text.
- **Communicate now**: Initiate communication with the recruiter of this position. There is no such button on the job card (the only two links that can be clicked in the card are the position name and company name, and clicking elsewhere on the card will display the details on the right); in the details on the right side of the search page and recommendation page, the button is in the row below the job name (along with "Favorite", "Report" and "WeChat scan code sharing"); on the job details page, it is at the top of the page, with "Interested" next to it.
- **Login**: `https://www.zhipin.com/web/user/`, you can use your mobile phone number plus SMS verification code, WeChat or App to scan the code to log in.

## interface
- Filter item: `https://www.zhipin.com/wapi/zpgeek/search/job/condition.json`, when opened as a web page, it is JSON, there are `experienceList`, `degreeList`, `salaryList`, `scaleList`, `stageList`, `jobTypeList`, etc., each item is `{code, name}`.
- Cities: `https://www.zhipin.com/wapi/zpgeek/search/job/hot/city.json` (popular cities) and `https://www.zhipin.com/wapi/zpCommon/data/cityGroup.json` (all cities, grouped by the first letter of Pinyin), the same is JSON.

## Known phenomenon
- The salary figures in the list and details on the right are drawn in the website's own font. The numbers are missing from the text, leaving only the words "-K·salary" or "yuan"; the same position is in clear text in `joblist.json` and `salaryDesc`.
- When not logged in: The top is "Login/Register", the list only shows the first few items (I have seen 4 items), and below it is "Log in to see more good jobs".
- 第一次打开搜索页时,网址可能先带上 `_security_check=1_<时间戳>`,页面加载一下后去掉。
- The position posted by the headhunter is labeled "headhunter", and the company name is displayed as an anonymous statement such as "a well-known listed manufacturing company."
- The recommended list will be mixed with positions that are not relevant to job search expectations (such as sales, investment recruitment).
- In the details on the right, there are instructions for "Go to the App to communicate with BOSS at any time" and "Go to the App".
- Salary screening is based on the intersection of ranges: when you select 20-50K, there are also positions in the list of 11-22K.
- After the number of people that can be communicated for the day is used up, click "Communicate Now": a box will pop up on the page with the title "You have reached the communication limit", and below it is "You have communicated with 150 bosses today, take a rest and come back tomorrow~" (the number of people you have seen is 150), there is only an "OK" button; the URL remains unchanged, and the pop-up box covers the original page.
- Too frequent access or abnormal environment will trigger risk control: the interface returns a prompt such as "There is an exception in your environment" (the risk control codes I have seen are 31 and 37), and the page may also pop up a verification code.
